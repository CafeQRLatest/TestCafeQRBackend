package com.restaurant.pos.order.service;

import com.restaurant.pos.common.service.CurrencyScaleService;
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
        sql("INSERT INTO clients (id) VALUES (:id)", Map.of("id", clientId));
        sql("INSERT INTO organizations (id) VALUES (:id)", Map.of("id", orgId));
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
}
