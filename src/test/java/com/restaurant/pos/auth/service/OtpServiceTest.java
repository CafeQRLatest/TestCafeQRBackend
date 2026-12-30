package com.restaurant.pos.auth.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class OtpServiceTest {

    private static final String EMAIL = "owner@example.test";

    private ValueOperations<String, String> values;
    private OtpService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class, withSettings().stubOnly());
        values = mock(ValueOperations.class, withSettings().stubOnly());
        when(redis.opsForValue()).thenReturn(values);
        service = new OtpService(redis);
    }

    /** No code was issued, so nothing may pass: a fixed "master" code would show up here. */
    @Test
    void noSixDigitCodeIsAcceptedWhenNoneWasIssued() {
        List<String> accepted = new ArrayList<>();
        // The service logs every attempt; a million of them would bury the test output.
        Logger logger = (Logger) LoggerFactory.getLogger(OtpService.class);
        Level previous = logger.getLevel();
        logger.setLevel(Level.OFF);
        try {
            for (int i = 0; i < 1_000_000; i++) {
                String code = String.format("%06d", i);
                if (service.verifyOtp(EMAIL, code)) {
                    accepted.add(code);
                }
            }
        } finally {
            logger.setLevel(previous);
        }

        assertThat(accepted.size()).as("codes accepted without being issued").isZero();
    }

    @Test
    void theIssuedCodeIsAccepted() {
        when(values.get("REG_OTP:" + EMAIL)).thenReturn("482913");

        assertThat(service.verifyOtp(EMAIL, " 482913 ")).isTrue();
        assertThat(service.verifyOtp(EMAIL, "482914")).isFalse();
    }
}
