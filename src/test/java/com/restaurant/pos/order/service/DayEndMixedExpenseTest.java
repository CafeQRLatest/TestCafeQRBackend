package com.restaurant.pos.order.service;

import com.restaurant.pos.common.service.CurrencyScaleService;
import com.restaurant.pos.common.tenant.TenantContext;
import com.restaurant.pos.expense.domain.Expense;
import com.restaurant.pos.expense.repository.ExpenseRepository;
import com.restaurant.pos.order.domain.Payment;
import com.restaurant.pos.order.domain.PaymentSplit;
import com.restaurant.pos.order.repository.PaymentRepository;
import com.restaurant.pos.order.repository.PaymentSplitRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DayEndMixedExpenseTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void mixedExpenseUsesTheAmountsEnteredNotAHalfSplit() throws Exception {
        TenantContext.setCurrentTenant(UUID.randomUUID());
        TenantContext.setCurrentOrg(UUID.randomUUID());
        ExpenseRepository expenses = mock(ExpenseRepository.class);
        PaymentRepository payments = mock(PaymentRepository.class);
        PaymentSplitRepository splits = mock(PaymentSplitRepository.class);
        CurrencyScaleService scale = mock(CurrencyScaleService.class);
        when(scale.decimalPlaces(any(), any())).thenReturn(2);

        var constructor = PaymentBalanceReportService.class.getDeclaredConstructors()[0];
        List<Object> known = List.of(expenses, payments, splits, scale);
        Object[] args = java.util.Arrays.stream(constructor.getParameterTypes())
                .map(type -> known.stream().filter(type::isInstance).findFirst().orElseGet(() -> mock(type)))
                .toArray();
        constructor.setAccessible(true);
        PaymentBalanceReportService service = (PaymentBalanceReportService) constructor.newInstance(args);

        Expense expense = Expense.builder().paymentMethod("MIXED").amount(new BigDecimal("100.00"))
                .docStatus("COMPLETED").activeFlag(Expense.ACTIVE_FLAG).build();
        expense.setId(UUID.randomUUID());
        when(expenses.findByClientIdAndOrgIdAndExpenseDateBetweenOrderByExpenseDateAsc(any(), any(), any(), any()))
                .thenReturn(List.of(expense));
        Payment payment = Payment.builder().paymentMethod("MIXED").docStatus("COMPLETED").isactive("Y").build();
        payment.setId(UUID.randomUUID());
        when(payments.findByExpenseId(expense.getId())).thenReturn(List.of(payment));
        when(splits.findByPaymentIdOrderByCreatedAtAsc(payment.getId())).thenReturn(List.of(
                PaymentSplit.builder().paymentMethod("CASH").amount(new BigDecimal("80.00")).build(),
                PaymentSplit.builder().paymentMethod("ONLINE").amount(new BigDecimal("20.00")).build()));

        var report = service.getPaymentTypeBalances(Instant.parse("2026-12-01T00:00:00Z"),
                Instant.parse("2026-12-02T00:00:00Z"), null, null);

        assertThat(report.getBalances())
                .filteredOn(row -> row.getPaymentMethod().equals("CASH"))
                .singleElement()
                .satisfies(row -> assertThat(row.getExpenseAmount()).isEqualByComparingTo("80.00"));
        assertThat(report.getBalances())
                .filteredOn(row -> row.getPaymentMethod().equals("ONLINE"))
                .singleElement()
                .satisfies(row -> assertThat(row.getExpenseAmount()).isEqualByComparingTo("20.00"));
    }
}
