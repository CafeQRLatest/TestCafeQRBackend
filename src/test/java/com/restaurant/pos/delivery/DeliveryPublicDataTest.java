package com.restaurant.pos.delivery;

import com.restaurant.pos.auth.service.CustomerAccessService;
import com.restaurant.pos.delivery.api.DeliveryCommandController;
import com.restaurant.pos.delivery.api.DeliveryQueryController;
import com.restaurant.pos.delivery.command.DeliveryCommandService;
import com.restaurant.pos.delivery.query.DeliveryQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Customer data must not be readable or writable without proof of who is asking. */
class DeliveryPublicDataTest {

    private final DeliveryQueryService queries = mock(DeliveryQueryService.class);
    private final DeliveryCommandService commands = mock(DeliveryCommandService.class);
    private final CustomerAccessService access = mock(CustomerAccessService.class);
    private final UUID clientId = UUID.randomUUID();

    private void call(RequestBuilder request) {
        doThrow(new SecurityException("sign in")).when(access).require(any(), any(), any());
        try {
            MockMvc mvc = MockMvcBuilders.standaloneSetup(
                    build(DeliveryQueryController.class, queries),
                    build(DeliveryCommandController.class, commands)).build();
            mvc.perform(request);
        } catch (Exception refused) {
            // a refusal surfaces as an exception without the global handler
        }
    }

    private Object build(Class<?> type, Object service) {
        var constructor = type.getConstructors()[0];
        Object[] args = java.util.Arrays.stream(constructor.getParameterTypes())
                .map(p -> p.isInstance(service) ? service : access).toArray();
        try {
            return constructor.newInstance(args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void orderListNeedsTheCustomer() {
        call(get("/api/delivery/orders").param("clientId", clientId.toString()).param("email", ""));
        verify(queries, never()).listOrders(any(), any());
    }

    @Test
    void profileReadNeedsTheCustomer() {
        call(get("/api/delivery/customer/profile").param("clientId", clientId.toString()).param("email", "a@x.test"));
        verify(queries, never()).getCustomerProfile(any(), any());
    }

    @Test
    void profileWriteNeedsTheCustomer() {
        call(post("/api/delivery/customer/profile").contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientId\":\"" + clientId + "\",\"email\":\"a@x.test\"}"));
        verify(commands, never()).saveCustomerProfile(any());
    }

    @Test
    void trackingNeedsTheOrderIdNotAGuessableNumber() {
        call(get("/api/delivery/orders/DEL-1700000000000").param("clientId", clientId.toString()));
        verify(queries, never()).getOrder(any(), any());
    }
}
