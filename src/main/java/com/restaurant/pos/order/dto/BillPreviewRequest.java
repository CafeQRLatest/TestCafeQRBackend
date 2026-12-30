package com.restaurant.pos.order.dto;

import lombok.Data;

import java.util.List;
import java.util.UUID;

@Data
public class BillPreviewRequest {
    /** The running orders to pay together (2 to 20). */
    private List<UUID> orderIds;
    /** Print only: a settled bill to reprint instead of unpaid orders. */
    private UUID billGroupId;
    /** Preview only: a bill discount, so the total returned is exactly what settling will record. */
    private java.math.BigDecimal discountAmount;
}
