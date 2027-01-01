package com.restaurant.pos.print.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.restaurant.pos.auth.repository.UserRepository;
import com.restaurant.pos.client.repository.ClientRepository;
import com.restaurant.pos.client.repository.OrganizationRepository;
import com.restaurant.pos.common.tenant.TenantContext;
import com.restaurant.pos.common.context.TimezoneResolver;
import com.restaurant.pos.purchasing.repository.CustomerRepository;
import com.restaurant.pos.order.domain.Order;
import com.restaurant.pos.order.dto.OrderPaymentDto;
import com.restaurant.pos.order.repository.OrderRepository;
import com.restaurant.pos.print.domain.PrintJob;
import com.restaurant.pos.print.repository.PrintJobAttemptRepository;
import com.restaurant.pos.print.repository.PrintJobRepository;
import com.restaurant.pos.common.service.SystemConfigurationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PrintJobServiceBillTest {

    private final UUID clientId = UUID.randomUUID();
    private PrintJobRepository jobs;
    private PrintJobService service;

    @BeforeEach
    void setUp() {
        TenantContext.setCurrentTenant(clientId);
        jobs = mock(PrintJobRepository.class);
        when(jobs.save(any())).thenAnswer(i -> i.getArgument(0));
        when(jobs.saveAll(any())).thenAnswer(i -> i.getArgument(0));
        TimezoneResolver timezone = mock(TimezoneResolver.class);
        when(timezone.resolveTimezone(any(), any())).thenReturn(ZoneId.of("UTC"));
        service = new PrintJobService(jobs, mock(PrintJobAttemptRepository.class), mock(OrderRepository.class),
                new ObjectMapper().registerModule(new JavaTimeModule()), mock(ClientRepository.class),
                mock(OrganizationRepository.class), mock(SystemConfigurationService.class),
                mock(CustomerRepository.class), timezone, mock(PrintSseService.class), mock(UserRepository.class));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private Order order(String orderNo, String invoiceNo, String table, String total) {
        Order order = Order.builder().id(UUID.randomUUID()).orderNo(orderNo).tableNumber(table)
                .grandTotal(new BigDecimal(total)).lines(new ArrayList<>()).build();
        order.setInvoiceNo(invoiceNo);
        order.setClientId(clientId);
        return order;
    }

    @Test
    void combinedPayloadListsBothInvoicesUnderAnIdThatIsNotAMember() {
        Order first = order("SO-1", "INV-1", "T1", "100.00");
        Order second = order("SO-2", "INV-2", "T2", "60.00");
        OrderPaymentDto cash = OrderPaymentDto.builder().paymentMethod("CASH").amount(new BigDecimal("160.00")).build();

        PrintJob job = service.enqueueCombinedBill(List.of(first, second), "MB-1", List.of(cash));

        @SuppressWarnings("unchecked")
        Map<String, Object> payload = (Map<String, Object>) service.payload(job).get("order");
        assertThat(payload.get("id")).isNotIn(first.getId().toString(), second.getId().toString());
        assertThat(payload.get("isCombinedBill")).isEqualTo(true);
        assertThat(payload.get("orderNo")).isEqualTo("MB-1");
        assertThat(payload.get("invoiceNo")).isEqualTo("INV-1, INV-2");
        assertThat(payload.get("tableNumber")).isEqualTo("T1 + T2");
        assertThat(new BigDecimal(payload.get("grandTotal").toString())).isEqualByComparingTo("160.00");
        assertThat((List<?>) payload.get("billSections")).hasSize(2);
        assertThat((List<?>) payload.get("payments")).hasSize(1);
    }

    @Test
    void sectionsWithoutATableAreHeadedByTheirOrderType() {
        Order table = order("SO-1", "INV-1", "T1", "100.00");
        table.setFulfillmentType("DINE_IN");
        Order takeaway = order("SO-2", "INV-2", null, "60.00");
        takeaway.setFulfillmentType("TAKEAWAY");

        PrintJob job = service.enqueueCombinedBill(List.of(table, takeaway), "MB-1", List.of());

        @SuppressWarnings("unchecked")
        Map<String, Object> payload = (Map<String, Object>) service.payload(job).get("order");
        List<?> sections = (List<?>) payload.get("billSections");
        assertThat(((Map<?, ?>) sections.get(0)).get("typeLabel")).isNull();
        assertThat(((Map<?, ?>) sections.get(1)).get("typeLabel")).isEqualTo("Takeaway");
        assertThat(payload.get("fulfillmentType")).isEqualTo("MIXED");
        assertThat(payload.get("tableNumber")).isEqualTo("T1");
    }

    @Test
    void combinedDedupeKeyDiffersFromTheFirstOrdersOwnBill() {
        Order first = order("SO-1", "INV-1", "T1", "100.00");
        Order second = order("SO-2", "INV-2", "T2", "60.00");

        PrintJob combined = service.enqueueCombinedBill(List.of(first, second), null, List.of());
        PrintJob single = service.enqueueForOrder(first, com.restaurant.pos.print.domain.PrintJobKind.BILL, "manual");

        assertThat(combined.getDedupeKey()).startsWith("bill-").isNotEqualTo(single.getDedupeKey());
        assertThat(combined.getOrderId()).isEqualTo(first.getId());
    }

    @Test
    void claimJobsFiltersByRequestedKindsAndSetsLeaseExpiry() {
        PrintJob kot = PrintJob.builder().id(UUID.randomUUID())
                .jobKind(com.restaurant.pos.print.domain.PrintJobKind.KOT)
                .status(com.restaurant.pos.print.domain.PrintJobStatus.PENDING)
                .attempts(0)
                .build();
        when(jobs.findClaimable(eq(clientId), any(), anyList(),
                eq(List.of(com.restaurant.pos.print.domain.PrintJobKind.KOT)), any(), any(), any()))
                .thenReturn(List.of(kot));

        List<PrintJob> claimed = service.claimJobs(3, List.of("KOT"));

        assertThat(claimed).hasSize(1);
        assertThat(claimed.get(0).getStatus()).isEqualTo(com.restaurant.pos.print.domain.PrintJobStatus.CLAIMED);
        assertThat(claimed.get(0).getLeaseExpiresAt()).isNotNull();
        assertThat(claimed.get(0).getAttempts()).isEqualTo(1);
    }

    @Test
    void markStaleClaimedJobsAmbiguousMovesTimedOutRowsWithoutRequeuing() {
        PrintJob stale = PrintJob.builder().id(UUID.randomUUID())
                .jobKind(com.restaurant.pos.print.domain.PrintJobKind.BILL)
                .status(com.restaurant.pos.print.domain.PrintJobStatus.CLAIMED)
                .build();
        when(jobs.findStaleClaimed(eq(com.restaurant.pos.print.domain.PrintJobStatus.CLAIMED), any(), any()))
                .thenReturn(List.of(stale));

        service.markStaleClaimedJobsAmbiguous();

        assertThat(stale.getStatus()).isEqualTo(com.restaurant.pos.print.domain.PrintJobStatus.HELD_AMBIGUOUS);
        assertThat(stale.getAmbiguous()).isTrue();
        verify(jobs).saveAll(List.of(stale));
    }
}
