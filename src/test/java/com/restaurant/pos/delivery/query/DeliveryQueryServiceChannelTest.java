package com.restaurant.pos.delivery.query;

import com.restaurant.pos.client.domain.Client;
import com.restaurant.pos.client.repository.ClientRepository;
import com.restaurant.pos.client.repository.OrganizationRepository;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DeliveryQueryServiceChannelTest {

    @Mock
    private ClientRepository clientRepository;
    @Mock
    private OrganizationRepository organizationRepository;
    @Mock
    private ProductRepository productRepository;

    @InjectMocks
    private DeliveryQueryService service;

    private final UUID clientId = UUID.randomUUID();

    private Product product(String name) {
        Product p = new Product();
        p.setId(UUID.randomUUID());
        p.setClientId(clientId);
        p.setName(name);
        p.setPrice(BigDecimal.TEN);
        return p;
    }

    @BeforeEach
    void setUp() {
        Client client = new Client();
        client.setSubscriptionStatus("ACTIVE");
        when(clientRepository.findById(clientId)).thenReturn(Optional.of(client));

        Product visible = product("Visible");
        Product hiddenOnDelivery = product("HiddenDelivery");
        hiddenOnDelivery.setHiddenChannelSet(Set.of(ProductChannel.DELIVERY));
        Product hiddenOnQr = product("HiddenQr");
        hiddenOnQr.setHiddenChannelSet(Set.of(ProductChannel.QR_SCAN));
        when(productRepository.findByClientIdAndOrgIdOrGlobalAndIsActiveTrue(clientId, null))
                .thenReturn(List.of(visible, hiddenOnDelivery, hiddenOnQr));
    }

    @Test
    void deliveryMenuOmitsProductsHiddenOnDeliveryOnly() {
        List<Map<String, Object>> menu = service.getMenu(clientId, null);
        assertThat(menu).extracting(m -> m.get("name"))
                .containsExactlyInAnyOrder("Visible", "HiddenQr");
    }
}
