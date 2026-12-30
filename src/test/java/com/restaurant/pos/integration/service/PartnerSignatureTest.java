package com.restaurant.pos.integration.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.pos.integration.controller.PartnerIntegrationController;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PartnerSignatureTest {

    private final PartnerIntegrationService service = mock(PartnerIntegrationService.class);
    private final PartnerIntegrationController controller = new PartnerIntegrationController(service, new ObjectMapper());

    @Test
    void unsignedOrderAndCancelAreRefused() {
        doThrow(new RuntimeException("unsigned")).when(service)
                .validatePartnerRequest(any(), any(), any(), any(), isNull());

        controller.ingestOrder("P", UUID.randomUUID(), null, null, "{}");
        controller.cancelOrder("P", UUID.randomUUID(), null, null, "{}");

        verify(service, never()).ingestPartnerOrder(any());
        verify(service, never()).cancelPartnerOrder(any());
    }

    @Test
    void nothingIsAcceptedUntilASecretIsConfigured() throws Exception {
        PartnerIntegrationService real = new PartnerIntegrationService(null, null, null, null, null, null, null);
        ReflectionTestUtils.setField(real, "defaultWebhookSecret", "");
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("guess".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String signature = HexFormat.of().formatHex(mac.doFinal("{}".getBytes(StandardCharsets.UTF_8)));

        assertThatThrownBy(() -> real.validatePartnerRequest("{}", "P", UUID.randomUUID(),
                Instant.now().getEpochSecond(), signature)).hasMessageContaining("not configured");
    }
}
