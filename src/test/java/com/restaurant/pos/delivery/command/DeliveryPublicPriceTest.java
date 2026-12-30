package com.restaurant.pos.delivery.command;

import com.restaurant.pos.client.domain.Client;
import com.restaurant.pos.client.repository.ClientRepository;
import com.restaurant.pos.client.repository.OrganizationRepository;
import com.restaurant.pos.common.service.SystemConfigurationService;
import com.restaurant.pos.order.repository.OrderRepository;
import com.restaurant.pos.payment.service.RazorpayService;
import com.restaurant.pos.product.domain.Product;
import com.restaurant.pos.product.domain.VariantGroup;
import com.restaurant.pos.product.domain.VariantOption;
import com.restaurant.pos.product.domain.ProductVariantMapping;
import com.restaurant.pos.product.repository.ProductRepository;
import org.junit.jupiter.api.BeforeEach;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** The server decides what a delivery cart costs and whether it was paid for. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DeliveryPublicPriceTest {

    @Mock private ClientRepository clientRepository;
    @Mock private OrganizationRepository organizationRepository;
    @Mock private ProductRepository productRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private SystemConfigurationService systemConfigurationService;
    @Mock private RazorpayService razorpayService;
    @InjectMocks private DeliveryCommandService service;

    private final UUID clientId = UUID.randomUUID();
    private final UUID orgId = UUID.randomUUID();
    private Product product;
    private VariantOption large;

    @BeforeEach
    void setUp() {
        product = new Product();
        product.setId(UUID.randomUUID());
        product.setClientId(clientId);
        product.setOrgId(orgId);
        product.setName("Latte");
        product.setPrice(BigDecimal.TEN);
        large = new VariantOption();
        large.setId(UUID.randomUUID());
        large.setName("Large");
        large.setAdditionalPrice(new BigDecimal("5"));
        VariantGroup size = new VariantGroup();
        size.setOptions(new ArrayList<>(List.of(large)));
        ProductVariantMapping mapping = new ProductVariantMapping();
        mapping.setVariantGroup(size);
        product.setVariantMappings(new ArrayList<>(List.of(mapping)));
        when(productRepository.findWithCategoryById(product.getId())).thenReturn(Optional.of(product));

        Client client = new Client();
        client.setSubscriptionStatus("ACTIVE");
        when(clientRepository.findById(clientId)).thenReturn(Optional.of(client));

        var config = mock(com.restaurant.pos.common.dto.ConfigurationDto.class);
        when(config.isOnlinePaymentEnabled()).thenReturn(true);
        when(config.getRazorpayKeyId()).thenReturn("key");
        when(config.getRazorpayKeySecret()).thenReturn("test-secret");
        when(systemConfigurationService.getConfigurationForClientAndBranch(clientId, orgId)).thenReturn(config);
        when(systemConfigurationService.resolveDefaultCurrencyCode(clientId, orgId)).thenReturn("XTS");
    }

    private Map<String, Object> item(int quantity, Object variantId) {
        Map<String, Object> item = new HashMap<>();
        item.put("productId", product.getId().toString());
        item.put("quantity", quantity);
        item.put("price", "0.01");
        item.put("variantPrice", "0.01");
        item.put("variantId", variantId);
        return item;
    }

    private BigDecimal quote(Map<String, Object> item) {
        ArgumentCaptor<BigDecimal> total = ArgumentCaptor.forClass(BigDecimal.class);
        try {
            service.createPaymentOrder(CreateDeliveryPaymentCommand.builder()
                    .clientId(clientId).orgId(orgId.toString()).items(List.of(item)).build());
        } catch (NullPointerException gatewayResponseNotStubbed) {
            // only the requested amount matters here
        }
        verify(razorpayService).createOrderWithKeys(any(), any(), total.capture(), any(), any(), any());
        return total.getValue();
    }

    @Test
    void clientPriceIsIgnored() {
        assertEquals(0, new BigDecimal("20").compareTo(quote(item(2, null))));
    }

    @Test
    void variantIsPricedFromTheCatalogue() {
        assertEquals(0, new BigDecimal("15").compareTo(quote(item(1, large.getId().toString()))));
    }

    @Test
    void unknownVariantAndNonPositiveQuantityAreRefused() {
        assertThrows(RuntimeException.class, () -> quote(item(1, UUID.randomUUID().toString())));
        assertThrows(RuntimeException.class, () -> quote(item(-2, null)));
        verify(razorpayService, never()).createOrderWithKeys(any(), any(), any(BigDecimal.class), any(), any(), any());
    }

    private CreateDeliveryOrderCommand paidOrder() {
        when(razorpayService.verifyPaymentSignatureWithSecret("order_1", "pay_1", "sig", "test-secret")).thenReturn(true);
        return CreateDeliveryOrderCommand.builder()
                .clientId(clientId).orgId(orgId.toString()).fulfillmentType("TAKEAWAY")
                .paymentMethod("ONLINE").razorpayOrderId("order_1").razorpayPaymentId("pay_1").razorpaySignature("sig")
                .items(List.of(item(1, null))).build();
    }

    @Test
    void paymentSmallerThanTheCartIsRefused() {
        when(razorpayService.fetchOrderAmountInPaise(anyString(), any(), any())).thenReturn(100L);
        RuntimeException error = assertThrows(RuntimeException.class, () -> service.placeOrder(paidOrder()));
        assertTrue(error.getMessage().contains("does not cover"), error.getMessage());
    }

    @Test
    void paymentCannotBeUsedTwice() {
        when(razorpayService.fetchOrderAmountInPaise(anyString(), any(), any())).thenReturn(1000L);
        when(orderRepository.existsByClientIdAndReferenceContaining(clientId, "pay_1")).thenReturn(true);
        RuntimeException error = assertThrows(RuntimeException.class, () -> service.placeOrder(paidOrder()));
        assertTrue(error.getMessage().contains("already been used"), error.getMessage());
    }
}
