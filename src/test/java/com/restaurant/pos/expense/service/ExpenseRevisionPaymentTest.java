package com.restaurant.pos.expense.service;

import com.restaurant.pos.accounting.service.AccountingPostingService;
import com.restaurant.pos.auth.repository.UserRepository;
import com.restaurant.pos.category.domain.ExpenseCategory;
import com.restaurant.pos.category.service.ExpenseCategoryPolicy;
import com.restaurant.pos.common.context.ContextProvider;
import com.restaurant.pos.expense.domain.Expense;
import com.restaurant.pos.expense.dto.ExpenseResponse;
import com.restaurant.pos.expense.dto.UpdateExpenseRequest;
import com.restaurant.pos.expense.idempotency.IdempotencyStore;
import com.restaurant.pos.expense.mapper.ExpenseMapper;
import com.restaurant.pos.expense.repository.ExpenseRepository;
import com.restaurant.pos.invoice.domain.Invoice;
import com.restaurant.pos.invoice.repository.InvoiceRepository;
import com.restaurant.pos.invoice.service.InvoiceService;
import com.restaurant.pos.order.domain.Payment;
import com.restaurant.pos.order.domain.PaymentSplit;
import com.restaurant.pos.order.repository.PaymentRepository;
import com.restaurant.pos.order.repository.PaymentSplitRepository;
import com.restaurant.pos.sequence.service.DocumentSequenceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Editing an expense must leave the payment matching what the user entered. */
class ExpenseRevisionPaymentTest {

    private final UUID clientId = UUID.randomUUID();
    private final UUID orgId = UUID.randomUUID();
    private final UUID expenseId = UUID.randomUUID();
    private final UUID categoryId = UUID.randomUUID();
    private final Instant date = Instant.parse("2026-12-01T10:00:00Z");

    private final ExpenseRepository expenseRepository = mock(ExpenseRepository.class);
    private final PaymentRepository paymentRepository = mock(PaymentRepository.class);
    private final PaymentSplitRepository splitRepository = mock(PaymentSplitRepository.class);
    private final AccountingPostingService accounting = mock(AccountingPostingService.class);
    private ExpenseService service;
    private Payment oldPayment;

    @BeforeEach
    void setUp() throws Exception {
        var constructor = ExpenseService.class.getDeclaredConstructors()[0];
        var categories = mock(com.restaurant.pos.category.repository.ExpenseCategoryRepository.class);
        var mapper = mock(ExpenseMapper.class);
        var invoiceService = mock(InvoiceService.class);
        var context = mock(ContextProvider.class);
        var policy = mock(ExpenseCategoryPolicy.class);
        List<Object> known = List.of(categories, expenseRepository, mapper, invoiceService, context, policy,
                paymentRepository, splitRepository, accounting);
        Object[] args = java.util.Arrays.stream(constructor.getParameterTypes())
                .map(type -> known.stream().filter(type::isInstance).findFirst().orElseGet(() -> mock(type)))
                .toArray();
        constructor.setAccessible(true);
        service = (ExpenseService) constructor.newInstance(args);

        when(context.getCurrentTenant()).thenReturn(clientId);
        when(context.getCurrentOrg()).thenReturn(orgId);
        when(context.getCurrentTimezone()).thenReturn(ZoneId.of("UTC"));
        when(policy.resolveWriteScope(any(), any(), any()))
                .thenReturn(new ExpenseCategoryPolicy.CategoryScope("BRANCH", orgId, false));
        ExpenseCategory category = mock(ExpenseCategory.class);
        when(category.getId()).thenReturn(categoryId);
        when(categories.findByIdAndClientIdAndOrgId(categoryId, clientId, orgId)).thenReturn(Optional.of(category));
        when(expenseRepository.save(any(Expense.class))).thenAnswer(inv -> inv.getArgument(0));
        when(invoiceService.createInvoice(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> inv.getArgument(0));
        ExpenseResponse response = ExpenseResponse.builder().paymentMethod("CASH").build();
        when(mapper.toExpenseResponse(any(), any(), anyString())).thenReturn(response);
    }

    private void existing(String method) {
        Expense old = Expense.builder()
                .categoryId(categoryId).expenseDate(date).paymentMethod(method)
                .amount(new BigDecimal("100.00")).docStatus("COMPLETED").paymentStatus("PAID")
                .activeFlag(Expense.ACTIVE_FLAG).revisionNumber(0).expenseNo("EXP-1")
                .build();
        old.setId(expenseId);
        old.setClientId(clientId);
        old.setOrgId(orgId);
        when(expenseRepository.findById(expenseId)).thenReturn(Optional.of(old));

        oldPayment = Payment.builder().paymentMethod(method).amountPaid(new BigDecimal("100.00"))
                .referenceNo("PAY-1").docStatus("COMPLETED").isactive("Y").build();
        oldPayment.setId(UUID.randomUUID());
        when(paymentRepository.findByExpenseId(expenseId)).thenReturn(List.of(oldPayment));
    }

    private UpdateExpenseRequest request(String method, String cash, String online, String description) {
        return UpdateExpenseRequest.builder()
                .categoryId(categoryId).expenseDate(date).amount(new BigDecimal("100.00"))
                .paymentMethod(method).description(description)
                .cashAmount(cash == null ? null : new BigDecimal(cash))
                .onlineAmount(online == null ? null : new BigDecimal(online))
                .build();
    }

    @Test
    void changingThePaymentMethodReplacesThePayment() {
        existing("CASH");

        service.updateExpense(expenseId, "k1", request("ONLINE", null, null, "rent"));

        assertThat(oldPayment.getDocStatus()).isEqualTo("VOID");
        verify(accounting).reversePayment(oldPayment, "Expense revised");
        verify(paymentRepository).save(org.mockito.ArgumentMatchers.argThat(
                p -> "ONLINE".equals(p.getPaymentMethod())));
    }

    @Test
    void changingTheCashOnlineSplitReplacesThePayment() {
        existing("MIXED");
        when(splitRepository.findByPaymentIdOrderByCreatedAtAsc(oldPayment.getId())).thenReturn(List.of(
                PaymentSplit.builder().paymentMethod("CASH").amount(new BigDecimal("80.00")).build(),
                PaymentSplit.builder().paymentMethod("ONLINE").amount(new BigDecimal("20.00")).build()));

        service.updateExpense(expenseId, "k2", request("MIXED", "30.00", "70.00", "rent"));

        assertThat(oldPayment.getDocStatus()).isEqualTo("VOID");
    }

    @Test
    void changingOnlyTheDescriptionKeepsThePayment() {
        existing("MIXED");
        when(splitRepository.findByPaymentIdOrderByCreatedAtAsc(oldPayment.getId())).thenReturn(List.of(
                PaymentSplit.builder().paymentMethod("CASH").amount(new BigDecimal("80.00")).build(),
                PaymentSplit.builder().paymentMethod("ONLINE").amount(new BigDecimal("20.00")).build()));

        service.updateExpense(expenseId, "k3", request("MIXED", "80", "20", "new note"));

        assertThat(oldPayment.getDocStatus()).isEqualTo("COMPLETED");
    }
}
