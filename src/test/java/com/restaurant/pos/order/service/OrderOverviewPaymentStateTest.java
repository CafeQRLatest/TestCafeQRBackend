package com.restaurant.pos.order.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class OrderOverviewPaymentStateTest {

    private static String state(String group, String payable, String paid) {
        return OrderOverviewService.paymentState(group, new BigDecimal(payable), new BigDecimal(paid));
    }

    @Test
    void partPaymentIsNotShownAsPaid() {
        assertThat(state("COMPLETED", "250.00", "100.00")).isEqualTo("PARTIAL");
        assertThat(state("COMPLETED", "250.00", "0")).isEqualTo("UNPAID");
        assertThat(state("COMPLETED", "250.00", "250.00")).isEqualTo("PAID");
        assertThat(state("COMPLETED", "250.00", "249.96")).isEqualTo("PAID");
        assertThat(state("CANCELLED", "250.00", "0")).isNull();
    }
}
