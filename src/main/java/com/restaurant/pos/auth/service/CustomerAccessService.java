package com.restaurant.pos.auth.service;

import com.restaurant.pos.client.repository.OrganizationRepository;
import io.jsonwebtoken.JwtException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/**
 * Proof that a delivery customer verified an email at one business. The token is issued after the
 * one-time code and is never a staff login: its subject cannot match any user.
 */
@Service
@RequiredArgsConstructor
public class CustomerAccessService {

    public static final String HEADER = "X-Customer-Token";
    private static final String SCOPE = "delivery:customer";
    private static final String SUBJECT_PREFIX = "delivery-customer:";

    private final JwtService jwtService;
    private final OrganizationRepository organizationRepository;

    public String issue(UUID clientId, String email) {
        return jwtService.generateScopedToken(SUBJECT_PREFIX + normalize(email),
                Map.of(JwtService.SCOPE_CLAIM, SCOPE, "clientId", clientId.toString()),
                Duration.ofDays(30).toMillis());
    }

    public void require(String token, UUID clientId, String email) {
        if (token == null || token.isBlank() || normalize(email).isEmpty() || clientId == null) {
            throw refused();
        }
        try {
            boolean matches = SCOPE.equals(jwtService.extractScope(token))
                    && (SUBJECT_PREFIX + normalize(email)).equals(jwtService.extractUsername(token))
                    && businessOf(clientId).toString()
                            .equals(jwtService.extractClaim(token, c -> c.get("clientId", String.class)));
            if (!matches) {
                throw refused();
            }
        } catch (JwtException | IllegalArgumentException invalid) {
            throw refused();
        }
    }

    /** The website may pass a branch id where the business id is expected. */
    private UUID businessOf(UUID id) {
        return organizationRepository.findById(id).map(o -> o.getClientId()).orElse(id);
    }

    private static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase();
    }

    private static AccessDeniedException refused() {
        return new AccessDeniedException("Please sign in again to see your details.");
    }
}
