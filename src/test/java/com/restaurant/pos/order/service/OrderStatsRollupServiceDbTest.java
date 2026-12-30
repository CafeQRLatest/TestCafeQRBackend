package com.restaurant.pos.order.service;

import com.restaurant.pos.client.repository.TerminalRepository;
import com.restaurant.pos.common.service.BranchContextService;
import com.restaurant.pos.common.service.CurrencyScaleService;
import com.restaurant.pos.common.tenant.TenantContext;
import com.restaurant.pos.order.dto.report.OrderOverviewQuery;
import com.restaurant.pos.order.dto.report.OrderOverviewResponse;
import com.restaurant.pos.order.dto.report.OrderOverviewRowDto;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Runs the rollup SQL against a migrated PostgreSQL database. Skipped unless one is given:
 * {@code mvn test -DskipTests=false -Dbilltest.url=jdbc:postgresql://127.0.0.1:55439/billtest -Dbilltest.user=billtest}
 */
@EnabledIfSystemProperty(named = "billtest.url", matches = ".+")
class OrderStatsRollupServiceDbTest {

    private SingleConnectionDataSource dataSource;
    private NamedParameterJdbcTemplate jdbc;
    private OrderStatsRollupService service;
    private final UUID clientId = UUID.randomUUID();
    private final UUID orgId = UUID.randomUUID();
    private final LocalDate day = LocalDate.of(2026, 3, 10);

    @BeforeEach
    void setUp() {
        dataSource = new SingleConnectionDataSource(System.getProperty("billtest.url"),
                System.getProperty("billtest.user"), "", true);
        jdbc = new NamedParameterJdbcTemplate(dataSource);
        sql("INSERT INTO clients (id, created_at, updated_at) VALUES (:id, now(), now())", Map.of("id", clientId));
        sql("INSERT INTO organizations (id, client_id, created_at, updated_at) VALUES (:id, :c, now(), now())",
                Map.of("id", orgId, "c", clientId));
        CurrencyScaleService scale = mock(CurrencyScaleService.class);
        when(scale.decimalPlaces(any(), any())).thenReturn(2);
        service = new OrderStatsRollupService(jdbc, new DataSourceTransactionManager(dataSource), scale);
    }

    @AfterEach
    void tearDown() {
        dataSource.destroy();
    }

    private void sql(String sql, Map<String, ?> params) {
        jdbc.update(sql, params);
    }

    private UUID order(String orderNo, String total) {
        UUID id = UUID.randomUUID();
        sql("INSERT INTO orders (id, client_id, org_id, order_no, order_type, order_status, payment_status, "
                + "grand_total, total_amount, order_date, created_at, isactive) VALUES "
                + "(:id, :c, :o, :no, 'SALE', 'COMPLETED', 'PAID', :t, :t, :d, :d, 'Y')",
                Map.of("id", id, "c", clientId, "o", orgId, "no", orderNo, "t", new BigDecimal(total),
                        "d", Timestamp.from(day.atTime(10, 0).toInstant(ZoneOffset.UTC))));
        return id;
    }

    private UUID payment(UUID orderId, String method, String amount) {
        UUID id = UUID.randomUUID();
        sql("INSERT INTO payments (id, client_id, org_id, order_id, payment_method, amount_paid, isactive) "
                + "VALUES (:id, :c, :o, :order, :m, :a, 'Y')",
                Map.of("id", id, "c", clientId, "o", orgId, "order", orderId, "m", method, "a", new BigDecimal(amount)));
        return id;
    }

    private void split(UUID paymentId, String method, String amount) {
        sql("INSERT INTO payment_splits (id, client_id, org_id, payment_id, payment_method, amount) "
                + "VALUES (:id, :c, :o, :p, :m, :a)",
                Map.of("id", UUID.randomUUID(), "c", clientId, "o", orgId, "p", paymentId,
                        "m", method, "a", new BigDecimal(amount)));
    }

    @Test
    void rollsUpPaymentsByMethodIncludingSplitTenders() {
        UUID mixed = payment(order("R-1", "100.00"), "MIXED", "100.00");
        split(mixed, "CASH", "60.00");
        split(mixed, "ONLINE", "40.00");
        payment(order("R-2", "25.00"), "CASH", "25.00");

        boolean done = service.recomputeDay(new OrderStatsRollupService.Branch(clientId, orgId, "UTC"), day);

        assertThat(done).isTrue();
        Map<String, BigDecimal> byMethod = new LinkedHashMap<>();
        jdbc.query("SELECT k, SUM(total) AS total FROM order_stats_daily WHERE client_id = :c AND org_id = :o "
                        + "AND stat_date = :d AND kind = 'PAYMENT' GROUP BY k ORDER BY k",
                new MapSqlParameterSource().addValue("c", clientId).addValue("o", orgId)
                        .addValue("d", java.sql.Date.valueOf(day)),
                rs -> { byMethod.put(rs.getString("k"), rs.getBigDecimal("total")); });
        assertThat(byMethod).containsOnly(
                Map.entry("CASH", new BigDecimal("85.00")), Map.entry("ONLINE", new BigDecimal("40.00")));
    }
    private void allocation(UUID paymentId, UUID orderId, String amount) {
        sql("INSERT INTO payment_allocations (id, client_id, org_id, payment_id, order_id, allocated_amount, status, isactive) "
                + "VALUES (:id, :c, :o, :p, :order, :a, 'POSTED', 'Y')",
                Map.of("id", UUID.randomUUID(), "c", clientId, "o", orgId, "p", paymentId, "order", orderId,
                        "a", new BigDecimal(amount)));
    }

    /** A settlement receipt is not tied to one order: only its allocations say what it paid. */
    private UUID receipt(String method, String amount) {
        UUID id = UUID.randomUUID();
        sql("INSERT INTO payments (id, client_id, org_id, payment_method, amount_paid, isactive) "
                + "VALUES (:id, :c, :o, :m, :a, 'Y')",
                Map.of("id", id, "c", clientId, "o", orgId, "m", method, "a", new BigDecimal(amount)));
        return id;
    }

    private UUID creditOrder(String orderNo, String total) {
        UUID id = order(orderNo, total);
        sql("UPDATE orders SET is_credit = true, payment_status = 'PARTIAL' WHERE id = :id", Map.of("id", id));
        return id;
    }

    private Map<String, BigDecimal> rollUp(String kind) {
        assertThat(service.recomputeDay(new OrderStatsRollupService.Branch(clientId, orgId, "UTC"), day)).isTrue();
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        jdbc.query("SELECT COALESCE(k, '') AS k, SUM(total) AS total FROM order_stats_daily WHERE client_id = :c "
                        + "AND org_id = :o AND stat_date = :d AND kind = :kind GROUP BY k ORDER BY k",
                new MapSqlParameterSource().addValue("c", clientId).addValue("o", orgId).addValue("kind", kind)
                        .addValue("d", java.sql.Date.valueOf(day)),
                rs -> { out.put(rs.getString("k"), rs.getBigDecimal("total")); });
        return out;
    }

    @Test
    void salesTotalIncludesRoundOff() {
        UUID id = order("RO-1", "100.00");
        sql("UPDATE orders SET total_amount = 100.40 WHERE id = :id", Map.of("id", id));
        payment(id, "CASH", "100.00");

        assertThat(rollUp("KPI")).containsOnly(Map.entry("", new BigDecimal("100.00")));
    }

    @Test
    void unpaidPartOfAPartlyPaidCreditOrderStaysAsCredit() {
        UUID id = creditOrder("C-1", "250.00");
        allocation(payment(id, "CASH", "100.00"), id, "100.00");

        assertThat(rollUp("PAYMENT")).containsOnly(
                Map.entry("CASH", new BigDecimal("100.00")), Map.entry("CREDIT", new BigDecimal("150.00")));
    }

    @Test
    void settlementReceiptIsCountedThroughItsAllocations() {
        UUID first = creditOrder("C-2", "100.00");
        UUID second = creditOrder("C-3", "50.00");
        UUID receipt = receipt("UPI", "150.00");
        allocation(receipt, first, "100.00");
        allocation(receipt, second, "50.00");

        assertThat(rollUp("PAYMENT")).containsOnly(Map.entry("UPI", new BigDecimal("150.00")));
    }

    @Test
    void onlyTheAllocatedPartOfALargerReceiptCountsAndSplitTendersScale() {
        UUID id = creditOrder("C-4", "50.00");
        UUID receipt = payment(id, "MIXED", "200.00");
        split(receipt, "CASH", "150.00");
        split(receipt, "CARD", "50.00");
        allocation(receipt, id, "50.00");

        assertThat(rollUp("PAYMENT")).containsOnly(
                Map.entry("CARD", new BigDecimal("12.50")), Map.entry("CASH", new BigDecimal("37.50")));
    }

    /** The live queries behind the screen: the table rows and the range summary. */
    @Test
    void liveTableAndSummaryShowPayableAmountAndPartPayment() {
        UUID id = creditOrder("L-1", "250.00");
        sql("UPDATE orders SET total_amount = 250.40 WHERE id = :id", Map.of("id", id));
        allocation(payment(id, "CASH", "100.00"), id, "100.00");

        CurrencyScaleService scale = mock(CurrencyScaleService.class);
        when(scale.decimalPlaces(any(), any())).thenReturn(2);
        OrderOverviewService overview = new OrderOverviewService(jdbc, mock(TerminalRepository.class),
                mock(BranchContextService.class), scale, service);
        OrderOverviewQuery query = new OrderOverviewQuery();
        query.setFrom(day.atStartOfDay().toInstant(ZoneOffset.UTC));
        query.setTo(day.atTime(23, 59).toInstant(ZoneOffset.UTC));

        TenantContext.setCurrentTenant(clientId);
        TenantContext.setCurrentOrg(orgId);
        try {
            OrderOverviewRowDto row = overview.getOrders(query).getContent().get(0);
            assertThat(row.getTotalAmount()).isEqualByComparingTo("250.00");
            assertThat(row.getPaidAmount()).isEqualByComparingTo("100.00");
            assertThat(row.getPaymentStatus()).isEqualTo("PARTIAL");

            OrderOverviewResponse summary = overview.getSummary(query);
            assertThat(summary.getRevenue()).isEqualByComparingTo("250.00");
            assertThat(summary.getByPayment()).extracting(b -> b.getKey() + "=" + b.getTotal().toPlainString())
                    .containsExactlyInAnyOrder("CASH=100.00", "CREDIT=150.00");
        } finally {
            TenantContext.clear();
        }
    }

}
