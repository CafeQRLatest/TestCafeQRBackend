package com.restaurant.pos.qrmenu.command;

import com.restaurant.pos.client.domain.Client;
import com.restaurant.pos.client.repository.ClientRepository;
import com.restaurant.pos.order.domain.Order;
import com.restaurant.pos.order.repository.OrderRepository;
import com.restaurant.pos.payment.service.RazorpayService;
import com.restaurant.pos.product.domain.Product;
import com.restaurant.pos.product.repository.ProductRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** A QR guest cannot set the price or declare the bill paid. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class QrPublicPriceTest {

    @Mock private ProductRepository productRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private ClientRepository clientRepository;
    @Mock private RazorpayService razorpayService;
    @Mock private com.restaurant.pos.common.service.SystemConfigurationService systemConfigurationService;
    @Mock private com.restaurant.pos.common.context.TimezoneResolver timezoneResolver;
    @Mock private com.restaurant.pos.common.service.CurrencyScaleService currencyScale;
    @InjectMocks private QrOrderCommandService service;

    @org.junit.jupiter.api.BeforeEach
    void scale() {
        when(currencyScale.decimalPlaces(any(), any())).thenReturn(2);
        when(systemConfigurationService.getConfigurationForClientAndBranch(any(), any()))
                .thenReturn(mock(com.restaurant.pos.common.dto.ConfigurationDto.class));
    }

    private final UUID clientId = UUID.randomUUID();
    private final UUID orgId = UUID.randomUUID();

    @Test
    void priceAndPaidFlagFromTheBrowserAreIgnored() {
        Product product = new Product();
        product.setId(UUID.randomUUID());
        product.setClientId(clientId);
        product.setOrgId(orgId);
        product.setName("Latte");
        product.setPrice(BigDecimal.TEN);
        when(productRepository.findWithCategoryById(product.getId())).thenReturn(Optional.of(product));
        Client client = new Client();
        client.setSubscriptionStatus("ACTIVE");
        when(clientRepository.findById(clientId)).thenReturn(Optional.of(client));
        when(systemConfigurationService.isModuleActive(any(), any(), any())).thenReturn(true);
        when(timezoneResolver.resolveTimezone(any(), any())).thenReturn(java.time.ZoneOffset.UTC);
        when(orderRepository.saveAndFlush(any(Order.class))).thenAnswer(i -> i.getArgument(0));

        Map<String, Object> payload = new HashMap<>();
        payload.put("items", List.of(Map.of("productId", product.getId().toString(), "quantity", 2, "price", "0.01")));
        payload.put("paymentStatus", "PAID");
        payload.put("paymentMethod", "RAZORPAY");
        payload.put("razorpayPaymentId", "pay_forged");

        try {
            service.processOrder(clientId, orgId, payload);
        } catch (NullPointerException collaboratorNotStubbed) {
            // the saved order is what matters
        }

        ArgumentCaptor<Order> saved = ArgumentCaptor.forClass(Order.class);
        verify(orderRepository).saveAndFlush(saved.capture());
        assertEquals(0, new BigDecimal("20").compareTo(saved.getValue().getGrandTotal()));
        assertEquals("PENDING", saved.getValue().getPaymentStatus());
    }

    @Mock private com.restaurant.pos.table.repository.RestaurantTableRepository tableRepository;
    @Mock private com.restaurant.pos.qrmenu.repository.QrOrderRepository qrOrderRepository;

    @Test
    void addingUnpaidItemsToAPaidTabLeavesItUnpaid() {
        Product product = new Product();
        product.setId(UUID.randomUUID());
        product.setClientId(clientId);
        product.setOrgId(orgId);
        product.setName("Latte");
        product.setPrice(BigDecimal.TEN);
        when(productRepository.findWithCategoryById(product.getId())).thenReturn(Optional.of(product));
        when(timezoneResolver.resolveTimezone(any(), any())).thenReturn(java.time.ZoneOffset.UTC);

        var table = new com.restaurant.pos.table.domain.RestaurantTable();
        table.setId(UUID.randomUUID());
        table.setClientId(clientId);
        table.setOrgId(orgId);
        table.setTableNumber("T1");
        table.setStatus("OCCUPIED");
        when(tableRepository.findById(table.getId())).thenReturn(Optional.of(table));

        Order paidTab = Order.builder().id(UUID.randomUUID()).orderStatus("KITCHEN").paymentStatus("PAID")
                .grandTotal(BigDecimal.TEN).totalAmount(BigDecimal.TEN).lines(new ArrayList<>()).build();
        paidTab.addLine(com.restaurant.pos.order.domain.OrderLine.builder().productId(UUID.randomUUID())
                .quantity(BigDecimal.ONE).unitPrice(BigDecimal.TEN).build());
        when(qrOrderRepository.findActiveOrdersByTable(any(), any(), any(), any(), any())).thenReturn(List.of(paidTab));
        when(orderRepository.saveAndFlush(any(Order.class))).thenAnswer(i -> i.getArgument(0));
        var invoice = com.restaurant.pos.invoice.domain.Invoice.builder()
                .status("PAID").totalAmount(BigDecimal.TEN).amountDue(BigDecimal.ZERO).build();
        when(invoiceRepository.findByOrderId(paidTab.getId())).thenReturn(List.of(invoice));

        try {
            service.processOrder(clientId, orgId, Map.of("tableId", table.getId().toString(),
                    "items", List.of(Map.of("productId", product.getId().toString(), "quantity", 1))));
        } catch (NullPointerException collaboratorNotStubbed) {
            // the saved order is what matters
        }

        verify(orderRepository).saveAndFlush(paidTab);
        assertEquals("PENDING", paidTab.getPaymentStatus());
        assertEquals(0, BigDecimal.TEN.compareTo(invoice.getAmountDue()), "the added item is still owed");
    }

    @Mock private com.restaurant.pos.invoice.repository.InvoiceRepository invoiceRepository;

    private Order onlineOrder(long paidMinorUnits) throws Exception {
        Product product = new Product();
        product.setId(UUID.randomUUID());
        product.setClientId(clientId);
        product.setOrgId(orgId);
        product.setName("Latte");
        product.setPrice(BigDecimal.TEN);
        when(productRepository.findWithCategoryById(product.getId())).thenReturn(Optional.of(product));
        when(timezoneResolver.resolveTimezone(any(), any())).thenReturn(java.time.ZoneOffset.UTC);
        when(orderRepository.saveAndFlush(any(Order.class))).thenAnswer(i -> i.getArgument(0));
        when(razorpayService.verifyPaymentSignature("order_1", "pay_1", "sig")).thenReturn(true);
        when(razorpayService.fetchOrder("order_1")).thenReturn(
                new com.fasterxml.jackson.databind.ObjectMapper().readTree("{\"amount\":" + paidMinorUnits + "}"));
        try {
            service.processOrder(clientId, orgId, Map.of(
                    "items", List.of(Map.of("productId", product.getId().toString(), "quantity", 1)),
                    "paymentStatus", "PAID", "paymentMethod", "RAZORPAY", "razorpayPaymentId", "pay_1",
                    "razorpayOrderId", "order_1", "razorpaySignature", "sig"));
        } catch (NullPointerException collaboratorNotStubbed) {
            // the saved order is what matters
        }
        ArgumentCaptor<Order> saved = ArgumentCaptor.forClass(Order.class);
        verify(orderRepository).saveAndFlush(saved.capture());
        return saved.getValue();
    }

    @Test
    void verifiedPaymentCoveringTheOrderIsPaid() throws Exception {
        assertEquals("PAID", onlineOrder(1000).getPaymentStatus());
    }

    @Test
    void verifiedPaymentThatIsTooSmallIsNotPaid() throws Exception {
        assertEquals("PENDING", onlineOrder(100).getPaymentStatus());
    }
}
