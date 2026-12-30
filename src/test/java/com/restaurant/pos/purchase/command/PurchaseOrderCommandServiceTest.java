package com.restaurant.pos.purchase.command;

import com.restaurant.pos.common.exception.BusinessException;
import com.restaurant.pos.common.tenant.TenantContext;
import com.restaurant.pos.inventory.service.InventoryService;
import com.restaurant.pos.invoice.repository.InvoiceRepository;
import com.restaurant.pos.order.domain.Order;
import com.restaurant.pos.order.domain.OrderLine;
import com.restaurant.pos.order.domain.OrderType;
import com.restaurant.pos.order.repository.OrderRepository;
import com.restaurant.pos.order.repository.PaymentRepository;
import com.restaurant.pos.purchase.domain.PurchaseOrder;
import com.restaurant.pos.purchase.mapper.PurchaseOrderDtoMapper;
import com.restaurant.pos.sequence.service.DocumentSequenceService;
import com.restaurant.pos.common.service.BranchContextService;
import com.restaurant.pos.sequence.domain.DocumentType;
import com.restaurant.pos.purchasing.domain.Vendor;
import com.restaurant.pos.purchasing.repository.VendorRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PurchaseOrderCommandServiceTest {

    private OrderRepository orderRepository;
    private PurchaseOrderDtoMapper mapper;
    private BranchContextService branchContext;
    private DocumentSequenceService documentSequenceService;
    private VendorRepository vendorRepository;
    private PurchaseOrderCommandService service;
    private InvoiceRepository invoiceRepository;
    private PaymentRepository paymentRepository;
    private com.restaurant.pos.accounting.service.AccountingPostingService accounting;
    private UUID clientId;
    private UUID orgId;
    private UUID vendorId;
    private UUID warehouseId;

    @BeforeEach
    void setUp() {
        orderRepository = mock(OrderRepository.class);
        mapper = mock(PurchaseOrderDtoMapper.class);
        branchContext = mock(BranchContextService.class);
        documentSequenceService = mock(DocumentSequenceService.class);
        vendorRepository = mock(VendorRepository.class);
        invoiceRepository = mock(InvoiceRepository.class);
        paymentRepository = mock(PaymentRepository.class);
        accounting = mock(com.restaurant.pos.accounting.service.AccountingPostingService.class);
        service = new PurchaseOrderCommandService(
                orderRepository,
                documentSequenceService,
                mapper,
                branchContext,
                mock(ApplicationEventPublisher.class),
                mock(InventoryService.class),
                invoiceRepository,
                paymentRepository,
                mock(PlatformTransactionManager.class),
                vendorRepository,
                accounting
        );
        clientId = UUID.randomUUID();
        orgId = UUID.randomUUID();
        vendorId = UUID.randomUUID();
        warehouseId = UUID.randomUUID();
        TenantContext.setCurrentTenant(clientId);
        TenantContext.setCurrentOrg(orgId);

        when(branchContext.requireWriteOrgId(any())).thenReturn(orgId);
        when(documentSequenceService.generateNextSequence(any(DocumentType.class), any())).thenReturn("PO-NEW");
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(vendorRepository.findByIdAndClientId(vendorId, clientId))
                .thenReturn(Optional.of(Vendor.builder().name("Acme").isactive("Y").build()));
    }

    @Test
    void inactiveVendorCannotBeUsedOnANewPurchase() {
        when(vendorRepository.findByIdAndClientId(vendorId, clientId))
                .thenReturn(Optional.of(Vendor.builder().name("Acme").isactive("N").build()));
        when(mapper.toEntity(any(CreatePurchaseOrderCommand.class))).thenReturn(purchase(null, "INV-9", false));

        assertThatThrownBy(() -> service.createPurchaseOrder(command(false, "INV-9"), null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("inactive");
        verify(orderRepository, never()).save(any(Order.class));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void revisingAConfirmedPurchaseReversesTheOldBillAndPaymentJournals() {
        PurchaseOrder confirmed = purchase("PO-0009", "INV-9009", false);
        confirmed.setId(UUID.randomUUID());
        confirmed.setClientId(clientId);
        confirmed.setOrgId(orgId);
        confirmed.setOrderStatus("CONFIRMED");
        OrderLine line = new OrderLine();
        line.setProductId(UUID.randomUUID());
        line.setQuantity(BigDecimal.ONE);
        line.setUnitPrice(BigDecimal.TEN);
        confirmed.addLine(line);
        var bill = new com.restaurant.pos.invoice.domain.Invoice();
        var payment = new com.restaurant.pos.order.domain.Payment();
        when(orderRepository.findByIdAndClientId(confirmed.getId(), clientId)).thenReturn(Optional.of(confirmed));
        when(invoiceRepository.findByOrderId(confirmed.getId())).thenReturn(List.of(bill));
        when(paymentRepository.findByOrderId(confirmed.getId())).thenReturn(List.of(payment));

        service.updatePurchaseOrder(confirmed.getId(),
                new com.restaurant.pos.purchase.command.UpdatePurchaseOrderCommand());

        verify(accounting).reverseInvoice(eq(bill), anyString());
        verify(accounting).reversePayment(eq(payment), anyString());
    }

    @Test
    void receivingAnInvoiceAlreadyReceivedFromTheSameVendorIsRejected() {
        PurchaseOrder prior = purchase("PO-0001", "INV-1001", true);
        when(orderRepository.findReceivedPurchasesByVendorAndReference(
                eq(clientId), eq(orgId), eq(vendorId), eq(OrderType.PURCHASE), eq("INV-1001"), any(UUID.class)))
                .thenReturn(List.of(prior));
        when(mapper.toEntity(any(CreatePurchaseOrderCommand.class))).thenReturn(purchase(null, "INV-1001", true));

        assertThatThrownBy(() -> service.createPurchaseOrder(command(true, "INV-1001"), null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("INV-1001")
                .hasMessageContaining("PO-0001")
                .hasMessageContaining("already received");
        verify(orderRepository, never()).save(any(Order.class));
    }

    @Test
    void firstReceiptOfAnInvoiceIsAccepted() {
        when(orderRepository.findReceivedPurchasesByVendorAndReference(any(), any(), any(), any(), anyString(), any(UUID.class)))
                .thenReturn(List.of());
        when(mapper.toEntity(any(CreatePurchaseOrderCommand.class))).thenReturn(purchase(null, "INV-2002", true));

        service.createPurchaseOrder(command(true, "INV-2002"), null);

        verify(orderRepository).save(any(Order.class));
    }

    @Test
    void draftOrdersDoNotChangeStockSoTheyAreNotChecked() {
        when(mapper.toEntity(any(CreatePurchaseOrderCommand.class))).thenReturn(purchase(null, "INV-3003", false));

        service.createPurchaseOrder(command(false, "INV-3003"), null);

        verify(orderRepository, never()).findReceivedPurchasesByVendorAndReference(any(), any(), any(), any(), anyString(), any(UUID.class));
        verify(orderRepository).save(any(Order.class));
    }

    @Test
    void receiptsWithoutAnInvoiceReferenceAreNotChecked() {
        when(mapper.toEntity(any(CreatePurchaseOrderCommand.class))).thenReturn(purchase(null, "   ", true));

        service.createPurchaseOrder(command(true, null), null);

        verify(orderRepository, never()).findReceivedPurchasesByVendorAndReference(any(), any(), any(), any(), anyString(), any(UUID.class));
        verify(orderRepository).save(any(Order.class));
    }

    @Test
    void recalculatesExactBillTotalWithBillRoundOffAndFourDecimalUnitPrice() {
        PurchaseOrder po = purchase(null, "FTX-B2B/94", false);
        po.setBillRoundOff(new BigDecimal("0.02"));
        OrderLine line = new OrderLine();
        line.setProductId(UUID.randomUUID());
        line.setQuantity(new BigDecimal("12"));
        line.setUnitPrice(new BigDecimal("22.4952"));
        line.setDiscountAmount(BigDecimal.ZERO);
        line.setTaxAmount(new BigDecimal("13.50"));
        po.setLines(List.of(line));
        when(mapper.toEntity(any(CreatePurchaseOrderCommand.class))).thenReturn(po);

        service.createPurchaseOrder(command(false, "FTX-B2B/94"), null);

        // 12 * 22.4952 = 269.9424 -> 269.94 (not 270.00); + 13.50 tax = 283.44; + 0.02 billRoundOff = 283.46
        assertThat(po.getTotalAmount()).isEqualByComparingTo("269.94");
        assertThat(po.getTotalTaxAmount()).isEqualByComparingTo("13.50");
        assertThat(po.getBillRoundOff()).isEqualByComparingTo("0.02");
        assertThat(po.getGrandTotal()).isEqualByComparingTo("283.46");
        assertThat(line.getUnitPriceExTax()).isEqualByComparingTo("22.4952");
        assertThat(line.getLineTotal()).isEqualByComparingTo("283.44");
    }

    @Test
    void ftxB2b94FullInvoicePersistsExactGrandTotal5836_94() {
        PurchaseOrder po = purchase(null, "FTX-B2B/94", false);
        po.setBillRoundOff(new BigDecimal("0.02"));
        OrderLine l1 = new OrderLine();
        l1.setProductId(UUID.randomUUID());
        l1.setQuantity(new BigDecimal("108"));
        l1.setUnitPrice(new BigDecimal("57.1885")); // 108 * 57.1885 = 6176.358 -> 6176.36
        l1.setDiscountAmount(new BigDecimal("617.40"));
        l1.setTaxAmount(new BigDecimal("277.96"));
        po.setLines(List.of(l1));
        when(mapper.toEntity(any(CreatePurchaseOrderCommand.class))).thenReturn(po);

        service.createPurchaseOrder(command(false, "FTX-B2B/94"), null);

        assertThat(po.getTotalAmount()).isEqualByComparingTo("6176.36");
        assertThat(po.getTotalDiscountAmount()).isEqualByComparingTo("617.40");
        assertThat(po.getTotalTaxAmount()).isEqualByComparingTo("277.96");
        assertThat(po.getBillRoundOff()).isEqualByComparingTo("0.02");
        assertThat(po.getGrandTotal()).isEqualByComparingTo("5836.94");
    }

    private CreatePurchaseOrderCommand command(boolean received, String reference) {
        CreatePurchaseOrderCommand cmd = new CreatePurchaseOrderCommand();
        cmd.setVendorId(vendorId);
        cmd.setWarehouseId(warehouseId);
        cmd.setOrgId(orgId);
        cmd.setIsReceived(received);
        cmd.setOrderStatus(received ? "COMPLETED" : "DRAFT");
        cmd.setPaymentMethod("CASH");
        cmd.setReference(reference);
        CreatePurchaseOrderCommand.PurchaseOrderLineCommand line = new CreatePurchaseOrderCommand.PurchaseOrderLineCommand();
        line.setProductId(UUID.randomUUID());
        line.setQuantity(BigDecimal.ONE);
        line.setUnitPrice(BigDecimal.TEN);
        line.setTaxRate(BigDecimal.ZERO);
        cmd.setLines(List.of(line));
        return cmd;
    }

    private PurchaseOrder purchase(String orderNo, String reference, boolean received) {
        PurchaseOrder po = new PurchaseOrder();
        po.setOrderType(OrderType.PURCHASE);
        po.setOrderNo(orderNo);
        po.setVendorId(vendorId);
        po.setWarehouseId(warehouseId);
        po.setReference(reference);
        po.setIsReceived(received);
        po.setOrderStatus(received ? "COMPLETED" : "DRAFT");
        po.setPaymentMethod("CASH");
        OrderLine line = new OrderLine();
        line.setProductId(UUID.randomUUID());
        line.setQuantity(BigDecimal.ONE);
        line.setUnitPrice(BigDecimal.TEN);
        line.setTaxRate(BigDecimal.ZERO);
        line.setTaxAmount(BigDecimal.ZERO);
        line.setDiscountAmount(BigDecimal.ZERO);
        po.setLines(new java.util.ArrayList<>(List.of(line)));
        return po;
    }
}
