package com.restaurant.pos.order.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * Edit of a completed sale plus its payment, applied in one transaction.
 * Exactly one of {@code settle} (cash/online/split payment) or {@code credit} (complete as credit) is set.
 */
@Data
@Schema(description = "Edit a completed order and settle it (or complete it as credit) in one transaction")
public class OrderReviseAndSettleRequest {

    @Valid
    @NotNull
    @Schema(description = "The order changes, same shape as PATCH /orders/{id}", requiredMode = Schema.RequiredMode.REQUIRED)
    private UpdateOrderRequest order;

    @Valid
    @Schema(description = "Payment for the revised order; omit when completing as credit")
    private OrderSettleRequest settle;

    @Schema(description = "Credit completion for the revised order; omit when settling with a payment")
    private OrderCreditCompletionRequest credit;
}
