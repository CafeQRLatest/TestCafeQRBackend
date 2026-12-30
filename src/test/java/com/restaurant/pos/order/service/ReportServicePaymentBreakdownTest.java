package com.restaurant.pos.order.service;

import com.restaurant.pos.accounting.domain.PaymentAllocation;
import com.restaurant.pos.accounting.repository.PaymentAllocationRepository;
import com.restaurant.pos.common.service.CurrencyScaleService;
import com.restaurant.pos.order.domain.Order;
import com.restaurant.pos.order.domain.Payment;
import com.restaurant.pos.order.domain.PaymentSplit;
import com.restaurant.pos.order.dto.report.PaymentBreakdownDto;
import com.restaurant.pos.order.repository.PaymentRepository;
import com.restaurant.pos.order.repository.PaymentSplitRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.when;

/** The report must split payments by the same rules as the Business Overview. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ReportServicePaymentBreakdownTest {

    @Mock private PaymentRepository paymentRepository;
    @Mock private PaymentSplitRepository paymentSplitRepository;
    @Mock private PaymentAllocationRepository paymentAllocationRepository;
    @Mock private CurrencyScaleService currencyScale;
    @InjectMocks private ReportService reportService;

    private final List<Payment> payments = new ArrayList<>();
    private final List<PaymentAllocation> allocations = new ArrayList<>();
    private final List<PaymentSplit> splits = new ArrayList<>();

    private static Order order(String total, boolean credit) {
        Order order = Order.builder().grandTotal(new BigDecimal(total)).isCredit(credit).build();
        order.setId(UUID.randomUUID());
        return order;
    }

    private Payment payment(Order order, String method, String amount) {
        Payment payment = Payment.builder().orderId(order == null ? null : order.getId())
                .paymentMethod(method).amountPaid(new BigDecimal(amount)).build();
        payment.setId(UUID.randomUUID());
        payment.setIsactive("Y");
        payments.add(payment);
        return payment;
    }

    private void allocation(Payment payment, Order order, String amount) {
        allocations.add(PaymentAllocation.builder().paymentId(payment.getId()).orderId(order.getId())
                .allocatedAmount(new BigDecimal(amount)).build());
    }

    private void split(Payment payment, String method, String amount) {
        splits.add(PaymentSplit.builder().paymentId(payment.getId()).paymentMethod(method)
                .amount(new BigDecimal(amount)).build());
    }

    private Map<String, String> breakdown(Order... orders) {
        when(currencyScale.decimalPlaces(any(), any())).thenReturn(2);
        when(paymentRepository.findByOrderIdIn(anyCollection())).thenAnswer(i -> payments.stream()
                .filter(p -> p.getOrderId() != null && i.<java.util.Collection<UUID>>getArgument(0).contains(p.getOrderId()))
                .toList());
        when(paymentRepository.findAllById(any())).thenAnswer(i -> {
            List<UUID> ids = new ArrayList<>();
            i.<Iterable<UUID>>getArgument(0).forEach(ids::add);
            return payments.stream().filter(p -> ids.contains(p.getId())).toList();
        });
        when(paymentAllocationRepository.findByOrderIdIn(anyCollection())).thenAnswer(i -> allocations.stream()
                .filter(a -> i.<java.util.Collection<UUID>>getArgument(0).contains(a.getOrderId())).toList());
        when(paymentAllocationRepository.findByPaymentIdIn(anyCollection())).thenAnswer(i -> allocations.stream()
                .filter(a -> i.<java.util.Collection<UUID>>getArgument(0).contains(a.getPaymentId())).toList());
        when(paymentSplitRepository.findByPaymentIdInOrderByCreatedAtAsc(anyCollection())).thenReturn(splits);
        return reportService.getPaymentBreakdown(List.of(orders)).stream().collect(Collectors.toMap(
                PaymentBreakdownDto::getPaymentMethod, d -> d.getTotalAmount().setScale(2).toPlainString()));
    }

    @Test
    void unpaidPartOfAPartlyPaidCreditOrderStaysAsCredit() {
        Order order = order("250.00", true);
        allocation(payment(order, "CASH", "100.00"), order, "100.00");

        assertThat(breakdown(order)).containsOnly(Map.entry("CASH", "100.00"), Map.entry("CREDIT", "150.00"));
    }

    @Test
    void settlementReceiptIsCountedThroughItsAllocations() {
        Order first = order("100.00", true);
        Order second = order("50.00", true);
        Payment receipt = payment(null, "UPI", "150.00");
        allocation(receipt, first, "100.00");
        allocation(receipt, second, "50.00");

        assertThat(breakdown(first, second)).containsOnly(Map.entry("UPI", "150.00"));
    }

    @Test
    void onlyTheAllocatedPartOfALargerReceiptCountsAndSplitTendersScale() {
        Order order = order("50.00", true);
        Payment receipt = payment(order, "MIXED", "200.00");
        split(receipt, "CASH", "150.00");
        split(receipt, "CARD", "50.00");
        allocation(receipt, order, "50.00");

        assertThat(breakdown(order)).containsOnly(Map.entry("CASH", "37.50"), Map.entry("CARD", "12.50"));
    }

    @Test
    void voidedAllocationDoesNotCountAsPaid() {
        Order order = order("80.00", true);
        allocation(payment(order, "CASH", "80.00"), order, "80.00");
        allocations.get(0).setIsactive("N");

        assertThat(breakdown(order)).containsOnly(Map.entry("CREDIT", "80.00"));
    }

    @Test
    void voidedRevisionCopyIsLeftOutEvenWhenStillMarkedCompleted() {
        Order live = order("100.00", false);
        payment(live, "CASH", "100.00");
        Order copy = order("100.00", false);
        copy.setOrderNo("SO-1_VOID_0");
        payment(copy, "CASH", "100.00");

        assertThat(breakdown(live, copy)).containsOnly(Map.entry("CASH", "100.00"));
    }

    @Test
    void paymentWithoutAllocationCountsAgainstItsOwnOrder() {
        Order order = order("100.00", false);
        payment(order, "CASH", "90.00");

        assertThat(breakdown(order)).containsOnly(Map.entry("CASH", "90.00"), Map.entry("UNASSIGNED", "10.00"));
    }
}
