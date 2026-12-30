package com.restaurant.pos.auth.service;

import com.restaurant.pos.client.repository.OrganizationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** A delivery customer's token opens only that customer's data at that business. */
class CustomerAccessServiceTest {

    private final UUID clientId = UUID.randomUUID();
    private CustomerAccessService access;

    @BeforeEach
    void setUp() {
        JwtService jwt = new JwtService();
        ReflectionTestUtils.setField(jwt, "privateKeyStr", "");
        ReflectionTestUtils.setField(jwt, "publicKeyStr", "");
        jwt.init();
        access = new CustomerAccessService(jwt, mock(OrganizationRepository.class));
    }

    @Test
    void ownerIsAllowed() {
        String token = access.issue(clientId, "Ann@Example.test");
        assertNotNull(token);
        assertDoesNotThrow(() -> access.require(token, clientId, "ann@example.test"));
    }

    @Test
    void missingOrForgedTokenIsRefused() {
        assertThrows(RuntimeException.class, () -> access.require(null, clientId, "ann@example.test"));
        assertThrows(RuntimeException.class, () -> access.require("x.y.z", clientId, "ann@example.test"));
    }

    @Test
    void anotherCustomerOrBusinessIsRefused() {
        String token = access.issue(clientId, "ann@example.test");
        assertThrows(RuntimeException.class, () -> access.require(token, clientId, "bob@example.test"));
        assertThrows(RuntimeException.class, () -> access.require(token, clientId, ""));
        assertThrows(RuntimeException.class, () -> access.require(token, UUID.randomUUID(), "ann@example.test"));
    }
}
