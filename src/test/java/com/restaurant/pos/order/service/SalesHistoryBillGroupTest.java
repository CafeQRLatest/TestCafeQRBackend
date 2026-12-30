package com.restaurant.pos.order.service;

import com.restaurant.pos.common.service.BranchContextService;
import com.restaurant.pos.common.service.CurrencyScaleService;
import com.restaurant.pos.common.tenant.TenantContext;
import com.restaurant.pos.client.repository.TerminalRepository;
import com.restaurant.pos.order.dto.report.SalesDashboardQuery;
import com.restaurant.pos.order.dto.report.SalesDashboardResponse;
import com.restaurant.pos.pos.sale.query.PosSaleProjectionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Runs the history SQL against a migrated PostgreSQL database. Skipped unless one is given:
 * {@code mvn test -DskipTests=false -Dbilltest.url=jdbc:postgresql://127.0.0.1:55439/billtest -Dbilltest.user=billtest}
 */
@EnabledIfSystemProperty(named = "billtest.url", matches = ".+")
class SalesHistoryBillGroupTest {

    private SingleConnectionDataSource dataSource;
    private NamedParameterJdbcTemplate jdbc;
    private SalesQueryService service;
    private final UUID clientId = UUID.randomUUID();
    private final UUID orgId = UUID.randomUUID();
    private final UUID billId = UUID.randomUUID();
    private final Instant now = Instant.now();

    @BeforeEach
    void setUp() {
        dataSource = new SingleConnectionDataSource(System.getProperty("billtest.url"),
                System.getProperty("billtest.user"), "", true);
        jdbc = new NamedParameterJdbcTemplate(dataSource);
        sql("INSERT INTO clients (id) VALUES (:id)", Map.of("id", clientId));
        sql("INSERT INTO organizations (id) VALUES (:id)", Map.of("id", orgId));
        sql("INSERT INTO bill_groups (id, client_id, org_id, bill_no) VALUES (:id, :c, :o, 'MB-1')",
                Map.of("id", billId, "c", clientId, "o", orgId));
        CurrencyScaleService scale = mock(CurrencyScaleService.class);
        when(scale.decimalPlaces(any(), any())).thenReturn(2);
        service = new SalesQueryService(jdbc, mock(TerminalRepository.class), new BranchContextService(), scale);
        TenantContext.setCurrentTenant(clientId);
        TenantContext.setCurrentOrg(orgId);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        dataSource.destroy();
    }

    private void sql(String sql, Map<String, ?> params) {
        jdbc.update(sql, params);
    }

    private void order(String orderNo, UUID bill, String status, String total, int minutesAgo, String table) {
        sql("INSERT INTO orders (id, client_id, org_id, order_no, order_type, order_status, payment_status, "
                + "grand_total, total_amount, order_date, created_at, isactive, bill_group_id, table_number) VALUES "
                + "(:id, :c, :o, :no, 'SALE', :status, 'PAID', :total, :total, :date, :date, 'Y', :bill, :table)",
                new MapSqlParameterSource()
                        .addValue("id", UUID.randomUUID()).addValue("c", clientId).addValue("o", orgId)
                        .addValue("no", orderNo).addValue("status", status).addValue("total", new BigDecimal(total))
                        .addValue("date", Timestamp.from(now.minusSeconds(60L * minutesAgo)))
                        .addValue("bill", bill, Types.OTHER).addValue("table", table)
                        .getValues());
    }

    private void line(String orderNo) {
        sql("INSERT INTO order_lines (id, order_id, isactive, quantity) "
                + "SELECT :id, o.id, 'Y', 3 FROM orders o WHERE o.order_no = :no AND o.client_id = :c",
                Map.of("id", UUID.randomUUID(), "no", orderNo, "c", clientId));
    }

    private SalesDashboardResponse dashboard(String search, int size) {
        return service.getDashboard(SalesDashboardQuery.builder()
                .from(now.minusSeconds(86_400)).to(now.plusSeconds(60))
                .status("COMPLETED_CANCELLED").q(search).orgId(orgId).page(0).size(size).groupBills(true).build());
    }

    private void billAndOneSingle() {
        order("A-1", billId, "COMPLETED", "10.00", 3, "T1");
        order("B-2", billId, "COMPLETED", "25.00", 2, "T2");
        order("C-3", null, "COMPLETED", "7.00", 1, "T3");
    }

    @Test
    void twoMembersReturnOneRowAndTotalElementsCountsBills() {
        billAndOneSingle();
        line("A-1");
        line("A-1");
        line("B-2");

        var page = dashboard(null, 20).getOrders();

        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(page.getContent()).extracting(row -> row.getOrderNo()).containsExactly("C-3", "B-2");
        var bill = page.getContent().get(1);
        assertThat(bill.getBillGroupId()).isEqualTo(billId);
        assertThat(bill.getBillNo()).isEqualTo("MB-1");
        assertThat(bill.getBillOrderCount()).isEqualTo(2);
        assertThat(bill.getBillTotal()).isEqualByComparingTo("35.00");
        assertThat(bill.getBillTableLabel()).isEqualTo("T1 + T2");
        assertThat(bill.getBillOrderNos()).isEqualTo("A-1, B-2");
        assertThat(bill.getBillItemCount()).as("lines, not quantity, across both orders").isEqualTo(3);
        assertThat(bill.getBillHasCancelled()).isFalse();
        assertThat(page.getContent().get(0).getBillGroupId()).isNull();
    }

    @Test
    void rowAppearsWhenOnlyAnOlderMemberMatchesSearch() {
        billAndOneSingle();

        var page = dashboard("A-1", 20).getOrders();

        assertThat(page.getContent()).hasSize(1);
        assertThat(page.getContent().get(0).getBillTotal()).isEqualByComparingTo("35.00");
    }

    @Test
    void pageSizeOneNeverSplitsABill() {
        billAndOneSingle();

        var page = dashboard(null, 1).getOrders();

        assertThat(page.getTotalPages()).isEqualTo(2);
        assertThat(page.getContent()).hasSize(1);
    }

    @Test
    void cancelledMemberIsExcludedFromBillTotalAndFlagged() {
        order("A-1", billId, "COMPLETED", "10.00", 3, "T1");
        order("B-2", billId, "CANCELLED", "25.00", 2, "T2");

        var bill = dashboard(null, 20).getOrders().getContent().get(0);

        assertThat(bill.getBillTotal()).isEqualByComparingTo("10.00");
        assertThat(bill.getBillHasCancelled()).isTrue();
        assertThat(bill.getBillOrderCount()).isEqualTo(2);
        assertThat(bill.getOrderNo()).as("the newer cancelled order must not stand for the bill").isEqualTo("A-1");
    }

    @Test
    void callersThatDoNotAskForGroupingStillSeeEveryOrder() {
        billAndOneSingle();

        var page = service.getDashboard(SalesDashboardQuery.builder()
                .from(now.minusSeconds(86_400)).to(now.plusSeconds(60))
                .status("COMPLETED_CANCELLED").orgId(orgId).page(0).size(20).build()).getOrders();

        assertThat(page.getTotalElements()).isEqualTo(3);
        assertThat(page.getContent()).extracting(row -> row.getOrderNo()).containsExactly("C-3", "B-2", "A-1");
        assertThat(page.getContent()).allSatisfy(row -> assertThat(row.getBillGroupId()).isNull());
    }

    @Test
    void summaryMoneyAndOrderCountUnchanged() {
        billAndOneSingle();

        var summary = dashboard(null, 20).getSummary();

        assertThat(summary.getTotalOrders()).isEqualTo(3);
        assertThat(summary.getGrandTotal()).isEqualByComparingTo("42.00");
    }

    @Test
    void posHistoryReturnsOneRowPerBill() throws Exception {
        billAndOneSingle();
        String query = java.util.Arrays.stream(PosSaleProjectionRepository.class.getMethods())
                .filter(m -> m.getName().equals("findSalesHistorySlice"))
                .findFirst().orElseThrow().getAnnotation(Query.class).value();
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("clientId", clientId)
                .addValue("orgId", orgId.toString(), Types.VARCHAR)
                .addValue("terminalId", null, Types.VARCHAR)
                .addValue("fromDate", Timestamp.from(now.minusSeconds(86_400)))
                .addValue("toDate", Timestamp.from(now.plusSeconds(60)))
                .addValue("status", null, Types.VARCHAR)
                .addValue("search", null, Types.VARCHAR);

        List<Map<String, Object>> rows = jdbc.queryForList(query, params);

        assertThat(rows).extracting(row -> row.get("orderNo")).containsExactly("C-3", "B-2");
        assertThat(rows.get(1).get("billNo")).isEqualTo("MB-1");
        assertThat((BigDecimal) rows.get(1).get("billTotal")).isEqualByComparingTo("35.00");

        params.addValue("search", "A-1", Types.VARCHAR);
        assertThat(jdbc.queryForList(query, params)).extracting(row -> row.get("orderNo")).containsExactly("A-1");

        params.addValue("search", null, Types.VARCHAR);
        sql("UPDATE orders SET order_status = 'CANCELLED' WHERE order_no = 'B-2' AND client_id = :c", Map.of("c", clientId));
        assertThat(jdbc.queryForList(query, params)).extracting(row -> row.get("orderNo")).containsExactly("C-3", "A-1");
    }
}
