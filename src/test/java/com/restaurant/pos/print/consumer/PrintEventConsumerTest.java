package com.restaurant.pos.print.consumer;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.pos.common.tenant.TenantContext;
import com.restaurant.pos.order.domain.Order;
import com.restaurant.pos.order.repository.OrderRepository;
import com.restaurant.pos.outbox.domain.OutboxEvent;
import com.restaurant.pos.outbox.processor.OutboxProcessor;
import com.restaurant.pos.outbox.repository.ProcessedEventRepository;
import com.restaurant.pos.print.domain.PrintJobKind;
import com.restaurant.pos.print.service.PrintJobService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class PrintEventConsumerTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void orderConfirmedKeepsTenantContextDuringEnqueueAndClearsAfter() throws Exception {
        UUID clientId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();

        OutboxProcessor outboxProcessor = mock(OutboxProcessor.class);
        PrintJobService printJobService = mock(PrintJobService.class);
        OrderRepository orderRepository = mock(OrderRepository.class);
        ProcessedEventRepository processedEventRepository = mock(ProcessedEventRepository.class);

        @SuppressWarnings("unchecked")
        Consumer<OutboxEvent>[] captured = new Consumer[1];
        doAnswer(inv -> {
            if ("ORDER_CONFIRMED".equals(inv.getArgument(0))) {
                captured[0] = inv.getArgument(1);
            }
            return null;
        }).when(outboxProcessor).registerHandler(any(), any());

        ObjectMapper mapper = new ObjectMapper();
        OutboxEvent event = OutboxEvent.builder()
                .id(UUID.randomUUID())
                .eventType("ORDER_CONFIRMED")
                .clientId(clientId)
                .orgId(orgId)
                .payload("{\"orderId\":\"" + orderId + "\"}")
                .build();

        Order order = new Order();
        order.setId(orderId);
        order.setClientId(clientId);
        order.setOrgId(orgId);

        when(outboxProcessor.parsePayload(event)).thenReturn(mapper.readTree(event.getPayload()));
        when(orderRepository.findByIdAndClientIdAndOrgId(orderId, clientId, orgId)).thenReturn(Optional.of(order));
        doAnswer(inv -> {
            assertThat(TenantContext.getCurrentTenant()).isEqualTo(clientId);
            assertThat(TenantContext.getCurrentOrg()).isEqualTo(orgId);
            return null;
        }).when(printJobService).enqueueForOrder(eq(order), eq(PrintJobKind.KOT), eq("outbox"));

        PrintEventConsumer consumer = new PrintEventConsumer(
                outboxProcessor, printJobService, orderRepository, processedEventRepository
        );
        consumer.registerHandlers();

        captured[0].accept(event);

        verify(printJobService).enqueueForOrder(order, PrintJobKind.KOT, "outbox");
        verify(processedEventRepository).save(any());
        assertThat(TenantContext.getCurrentTenant()).isNull();
        assertThat(TenantContext.getCurrentOrg()).isNull();
    }
}
