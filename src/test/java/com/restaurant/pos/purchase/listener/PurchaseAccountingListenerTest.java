package com.restaurant.pos.purchase.listener;

import com.restaurant.pos.accounting.service.AccountingPostingService;
import com.restaurant.pos.inventory.service.InventoryService;
import com.restaurant.pos.invoice.domain.Invoice;
import com.restaurant.pos.invoice.repository.InvoiceRepository;
import com.restaurant.pos.order.domain.Order;
import com.restaurant.pos.order.domain.Payment;
import com.restaurant.pos.order.repository.PaymentRepository;
import com.restaurant.pos.order.repository.PaymentSplitRepository;
import com.restaurant.pos.purchase.event.PurchaseOrderCompletedEvent;
import com.restaurant.pos.purchase.event.PurchaseOrderVoidedEvent;
import com.restaurant.pos.sequence.service.DocumentSequenceService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PurchaseAccountingListenerTest {

    private final InvoiceRepository invoices = mock(InvoiceRepository.class);
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final AccountingPostingService accounting = mock(AccountingPostingService.class);

    private Order purchase() {
        Order order = Order.builder().id(UUID.randomUUID()).orderNo("PO-1")
                .grandTotal(new BigDecimal("1000")).paymentStatus("PAID").paymentMethod("CASH").build();
        order.setClientId(UUID.randomUUID());
        order.setOrgId(UUID.randomUUID());
        return order;
    }

    @Test
    void receivedPurchasePostsItsBillAndPayment() {
        when(invoices.save(any(Invoice.class))).thenAnswer(i -> i.getArgument(0));
        when(payments.save(any(Payment.class))).thenAnswer(i -> i.getArgument(0));
        Order order = purchase();

        new PurchaseOrderVendorBillListener(invoices, payments, mock(PaymentSplitRepository.class),
                mock(DocumentSequenceService.class), accounting)
                .onPurchaseOrderCompleted(new PurchaseOrderCompletedEvent(order));

        verify(accounting).replaceInvoiceJournal(eq(order), any(Invoice.class), anyString());
        verify(accounting).postPayment(eq(order), any(Payment.class));
    }

    @Test
    void voidedPurchaseReversesItsBillAndPayment() {
        Order order = purchase();
        Invoice bill = new Invoice();
        Payment payment = new Payment();
        when(invoices.findByOrderId(order.getId())).thenReturn(List.of(bill));
        when(payments.findByOrderId(order.getId())).thenReturn(List.of(payment));

        new PurchaseOrderVoidListener(invoices, payments, mock(InventoryService.class), accounting)
                .onPurchaseOrderVoided(new PurchaseOrderVoidedEvent(order));

        verify(accounting).reverseInvoice(eq(bill), anyString());
        verify(accounting).reversePayment(eq(payment), anyString());
    }
}
