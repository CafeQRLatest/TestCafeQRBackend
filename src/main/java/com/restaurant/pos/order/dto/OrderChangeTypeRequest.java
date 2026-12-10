package com.restaurant.pos.order.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.UUID;

@Data
@Schema(description = "Request payload for changing the order type (fulfillment type) of an open order")
public class OrderChangeTypeRequest {

    @Schema(description = "Target fulfillment type: DINE_IN, TAKEAWAY or DELIVERY", requiredMode = Schema.RequiredMode.REQUIRED)
    private String fulfillmentType;

    @Schema(description = "Target table UUID; required when changing to DINE_IN")
    private UUID tableId;

    @Schema(description = "Delivery address; recorded on the order when changing to DELIVERY")
    private String deliveryAddress;

    @Schema(description = "Customer name; optional, set when changing to DELIVERY")
    private String customerName;

    @Schema(description = "Customer phone; optional, set when changing to DELIVERY")
    private String customerPhone;
}
