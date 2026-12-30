package com.restaurant.pos.order.service;

import com.restaurant.pos.common.dto.ConfigurationDto;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class OrderCalculationServiceRoundOffTest {

    private final OrderCalculationService service = new OrderCalculationService();

    private static ConfigurationDto config(String mode) {
        return ConfigurationDto.builder()
                .roundOffEnabled(true)
                .roundOffMode(mode)
                .roundOffManualLimit(BigDecimal.ONE)
                .roundOffAutoFactor(BigDecimal.ONE)
                .build();
    }

    @Test
    void fixedRoundOffIsAcceptedBeyondManualLimit() {
        assertThat(service.roundOffFor(new BigDecimal("97.00"), new BigDecimal("3.00"), "MANUAL", true, config("MANUAL")))
                .isEqualByComparingTo("3.00");
    }

    @Test
    void fixedZeroStaysZeroInAutomaticMode() {
        assertThat(service.roundOffFor(new BigDecimal("99.60"), BigDecimal.ZERO, "AUTOMATIC", true, config("AUTOMATIC")))
                .isEqualByComparingTo("0");
    }

    @Test
    void combinedTotalIsRoundedByTheConfiguredRule() {
        assertThat(service.roundOffFor(new BigDecimal("99.60"), null, null, false, config("AUTOMATIC")))
                .isEqualByComparingTo("0.40");
    }
}
