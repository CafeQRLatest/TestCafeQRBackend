package com.restaurant.pos.payment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.pos.hardwareorder.domain.HardwareOrder;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class MetaCapiServiceTest {

    @Test
    @SuppressWarnings("unchecked")
    void buildPurchasePayloadUsesOrderIdForDeduplicationAndHashesPii() {
        HttpClient client = mock(HttpClient.class);
        MetaCapiService service = new MetaCapiService(new ObjectMapper(), client);
        ReflectionTestUtils.setField(service, "accessToken", "test-token");
        ReflectionTestUtils.setField(service, "eventSourceUrl", "https://www.cafeqr.in/");

        HardwareOrder order = HardwareOrder.builder()
                .planId("PRO")
                .customerName("Arun Kumar")
                .customerEmail(" Arun@Example.com ")
                .customerPhone("+91 98765 43210")
                .city("Kochi")
                .pincode("682001")
                .country("IN")
                .currency("INR")
                .amountPaise(799900L)
                .razorpayOrderId("order_RZP123")
                .build();

        Map<String, Object> root = service.buildPurchasePayload(order, 1734600000L);
        assertThat(root).containsEntry("access_token", "test-token");
        assertThat(root).doesNotContainKey("test_event_code");

        List<Map<String, Object>> data = (List<Map<String, Object>>) root.get("data");
        assertThat(data).hasSize(1);
        Map<String, Object> event = data.get(0);
        assertThat(event)
                .containsEntry("event_name", "Purchase")
                .containsEntry("event_time", 1734600000L)
                .containsEntry("event_id", "order_RZP123")
                .containsEntry("action_source", "website")
                .containsEntry("event_source_url", "https://www.cafeqr.in/");

        Map<String, Object> userData = (Map<String, Object>) event.get("user_data");
        assertThat((List<String>) userData.get("em")).first().asString().hasSize(64);
        assertThat((List<String>) userData.get("ph")).first().asString().hasSize(64);
        assertThat((List<String>) userData.get("fn")).first().asString().hasSize(64);
        assertThat((List<String>) userData.get("country")).first().asString().hasSize(64);

        Map<String, Object> customData = (Map<String, Object>) event.get("custom_data");
        assertThat(customData)
                .containsEntry("currency", "INR")
                .containsEntry("content_name", "PRO")
                .containsEntry("order_id", "order_RZP123");
        assertThat((BigDecimal) customData.get("value")).isEqualByComparingTo("7999.00");
    }

    @Test
    void skipsHttpCallWhenDisabled() {
        HttpClient client = mock(HttpClient.class);
        MetaCapiService service = new MetaCapiService(new ObjectMapper(), client);
        ReflectionTestUtils.setField(service, "enabled", false);

        service.sendPurchase(HardwareOrder.builder().razorpayOrderId("order_1").build());
        verifyNoInteractions(client);
    }

    @Test
    @SuppressWarnings("unchecked")
    void normalizesPhonesForIndiaAndAbroadAndIncludesUnhashedMatchIds() {
        HttpClient client = mock(HttpClient.class);
        MetaCapiService service = new MetaCapiService(new ObjectMapper(), client);
        ReflectionTestUtils.setField(service, "accessToken", "test-token");

        HardwareOrder bareIndia = HardwareOrder.builder()
                .customerPhone("9876543210")
                .currency("INR")
                .amountPaise(249900L)
                .razorpayOrderId("order_IN1")
                .build();
        HardwareOrder e164India = HardwareOrder.builder()
                .customerPhone("+91 98765 43210")
                .currency("INR")
                .amountPaise(249900L)
                .razorpayOrderId("order_IN2")
                .build();
        HardwareOrder abroadUae = HardwareOrder.builder()
                .customerPhone("+971 50 123 4567")
                .currency("USD")
                .amountPaise(3200L)
                .razorpayOrderId("order_AE1")
                .build();

        Map<String, Object> bareData = ((List<Map<String, Object>>) service
                .buildPurchasePayload(bareIndia, 1734600000L, "fb.1.123.456", "fb.1.123.abc", "203.0.113.5", "Mozilla/5.0")
                .get("data")).get(0);
        Map<String, Object> e164Data = ((List<Map<String, Object>>) service
                .buildPurchasePayload(e164India, 1734600000L)
                .get("data")).get(0);
        Map<String, Object> uaeData = ((List<Map<String, Object>>) service
                .buildPurchasePayload(abroadUae, 1734600000L)
                .get("data")).get(0);

        Map<String, Object> bareUser = (Map<String, Object>) bareData.get("user_data");
        Map<String, Object> e164User = (Map<String, Object>) e164Data.get("user_data");
        Map<String, Object> uaeUser = (Map<String, Object>) uaeData.get("user_data");

        assertThat(bareUser.get("ph")).isEqualTo(e164User.get("ph"));
        String expectedUaeHash;
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest("971501234567".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            expectedUaeHash = java.util.HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
        assertThat(uaeUser.get("ph")).isEqualTo(List.of(expectedUaeHash));
        assertThat(bareUser)
                .containsEntry("fbp", "fb.1.123.456")
                .containsEntry("fbc", "fb.1.123.abc")
                .containsEntry("client_ip_address", "203.0.113.5")
                .containsEntry("client_user_agent", "Mozilla/5.0");
    }

    @Test
    @SuppressWarnings("unchecked")
    void buildCrmPurchasePayloadUsesSystemGeneratedSourceAndHashesPii() {
        HttpClient client = mock(HttpClient.class);
        MetaCapiService service = new MetaCapiService(new ObjectMapper(), client);
        ReflectionTestUtils.setField(service, "accessToken", "test-token");

        Map<String, Object> root = service.buildCrmPurchasePayload(
                "CQ-INV-00042",
                349600L,
                "INR",
                "Shafeek Khan",
                "Shafeek@Nilkamlhotel.in",
                "8275746501",
                "Nasik",
                "KOT, CREDIT_LEDGER",
                1734860000L);

        Map<String, Object> event = ((List<Map<String, Object>>) root.get("data")).get(0);
        assertThat(event)
                .containsEntry("event_name", "Purchase")
                .containsEntry("event_id", "CQ-INV-00042")
                .containsEntry("action_source", "system_generated")
                .containsEntry("event_time", 1734860000L);

        Map<String, Object> userData = (Map<String, Object>) event.get("user_data");
        assertThat((List<String>) userData.get("ph")).first().asString().hasSize(64);
        assertThat((List<String>) userData.get("em")).first().asString().hasSize(64);
        assertThat((List<String>) userData.get("fn")).first().asString().hasSize(64);
        assertThat((List<String>) userData.get("ln")).first().asString().hasSize(64);
        assertThat((List<String>) userData.get("ct")).first().asString().hasSize(64);

        Map<String, Object> customData = (Map<String, Object>) event.get("custom_data");
        assertThat(customData)
                .containsEntry("event_source", "crm")
                .containsEntry("lead_event_source", "Cafe QR CRM")
                .containsEntry("lead_status", "Converted")
                .containsEntry("currency", "INR")
                .containsEntry("order_id", "CQ-INV-00042");
        assertThat((BigDecimal) customData.get("value")).isEqualByComparingTo("3496.00");
    }

    @Test
    @SuppressWarnings("unchecked")
    void buildCrmPurchasePayloadIncludesFbpFbcAndInrCountryHash() {
        HttpClient client = mock(HttpClient.class);
        MetaCapiService service = new MetaCapiService(new ObjectMapper(), client);
        ReflectionTestUtils.setField(service, "accessToken", "test-token");

        Map<String, Object> root = service.buildCrmPurchasePayload(
                "CQ-INV-00099",
                249900L,
                "INR",
                "Anand Nair",
                "anand@example.com",
                "9876543210",
                "Thrissur",
                "Base POS",
                1734860000L,
                "fb.1.1734860000.12345",
                "fb.1.1734860000.AbCdEf");

        Map<String, Object> event = ((List<Map<String, Object>>) root.get("data")).get(0);
        Map<String, Object> userData = (Map<String, Object>) event.get("user_data");
        assertThat(userData)
                .containsEntry("fbp", "fb.1.1734860000.12345")
                .containsEntry("fbc", "fb.1.1734860000.AbCdEf");
        assertThat((List<String>) userData.get("country")).first().asString().hasSize(64);
    }
}
