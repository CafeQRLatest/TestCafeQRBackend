package com.restaurant.pos.delivery.command;

import com.restaurant.pos.product.domain.Product;
import com.restaurant.pos.product.domain.ProductChannel;
import com.restaurant.pos.product.repository.ProductRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DeliveryCommandServiceChannelTest {

    @Mock
    private ProductRepository productRepository;

    @InjectMocks
    private DeliveryCommandService service;

    private final UUID clientId = UUID.randomUUID();
    private final UUID orgId = UUID.randomUUID();
    private Product product;

    @BeforeEach
    void setUp() {
        product = new Product();
        product.setId(UUID.randomUUID());
        product.setClientId(clientId);
        product.setOrgId(orgId);
        product.setName("Latte");
        product.setPrice(BigDecimal.TEN);
        when(productRepository.findWithCategoryById(product.getId())).thenReturn(Optional.of(product));
    }

    @Test
    void productVisibleOnDeliveryIsOrderable() {
        assertThat(service.findDeliverableProduct(product.getId(), clientId, orgId)).contains(product);
    }

    @Test
    void productHiddenOnDeliveryIsRejected() {
        product.setHiddenChannelSet(Set.of(ProductChannel.DELIVERY));
        assertThat(service.findDeliverableProduct(product.getId(), clientId, orgId)).isEmpty();
    }

    @Test
    void productHiddenOnlyOnQrScanIsStillOrderableOnDelivery() {
        product.setHiddenChannelSet(Set.of(ProductChannel.QR_SCAN));
        assertThat(service.findDeliverableProduct(product.getId(), clientId, orgId)).contains(product);
    }

    @Test
    void unavailableProductIsRejected() {
        product.setAvailable(false);
        assertThat(service.findDeliverableProduct(product.getId(), clientId, orgId)).isEmpty();
    }
}
