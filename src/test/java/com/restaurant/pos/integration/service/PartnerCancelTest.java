package com.restaurant.pos.integration.service;

import com.restaurant.pos.client.domain.Organization;
import com.restaurant.pos.common.exception.BusinessException;
import com.restaurant.pos.integration.dto.PartnerOrderCancelDto;
import com.restaurant.pos.order.domain.Order;
import com.restaurant.pos.order.repository.OrderRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PartnerCancelTest {

    @Mock private com.restaurant.pos.client.repository.OrganizationRepository organizationRepository;
    @Mock private OrderRepository orderRepository;
    @InjectMocks private PartnerIntegrationService service;

    @Test
    void aSettledOrderCannotBeCancelledByThePartner() {
        UUID store = UUID.randomUUID();
        Organization organization = mock(Organization.class);
        when(organization.getId()).thenReturn(store);
        when(organizationRepository.findById(store)).thenReturn(Optional.of(organization));
        when(orderRepository.findByOrgIdAndReference(store, "P-1"))
                .thenReturn(Optional.of(Order.builder().orderStatus("COMPLETED").paymentStatus("PAID").build()));
        PartnerOrderCancelDto request = new PartnerOrderCancelDto();
        request.setStoreId(store);
        request.setPartnerOrderId("P-1");

        assertThatThrownBy(() -> service.cancelPartnerOrder(request)).isInstanceOf(BusinessException.class);
        verify(orderRepository, never()).save(any());
    }
}
