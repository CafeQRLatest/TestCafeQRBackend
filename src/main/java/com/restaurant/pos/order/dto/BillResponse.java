package com.restaurant.pos.order.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BillResponse {
    private UUID id;
    private String billNo;
    private List<OrderResponseDto> orders;
    /** Sum of the orders' totals before round-off. */
    private BigDecimal subtotal;
    private BigDecimal roundOffAmount;
    private BigDecimal total;
    private List<OrderPaymentDto> payments;
}
