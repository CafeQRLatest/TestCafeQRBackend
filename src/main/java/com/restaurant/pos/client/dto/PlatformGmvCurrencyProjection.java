package com.restaurant.pos.client.dto;

import java.math.BigDecimal;

public interface PlatformGmvCurrencyProjection {
    String getCurrency();
    BigDecimal getTotalGmv();
    Long getOrderCount();
}
