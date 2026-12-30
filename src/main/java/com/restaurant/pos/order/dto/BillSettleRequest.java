package com.restaurant.pos.order.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** One payment for several orders. Loyalty redemption is deliberately not supported. */
@Data
public class BillSettleRequest {
    private List<UUID> orderIds;
    /** The subtotal the cashier saw; settling is refused if the orders changed since. */
    private BigDecimal expectedSubtotal;
    private String paymentMethod;
    private BigDecimal amountPaid;
    /** Extra discount on the whole bill, on top of discounts already on the orders. */
    private BigDecimal discountAmount;
    private BigDecimal roundOffAmount;
    private String roundOffMode;
    private List<OrderSettleRequest.PaymentSplitRequest> paymentSplits;
    private String referenceNo;
    private UUID creditCustomerId;
    private UUID customerId;
    private String customerName;
    private String customerPhone;
    private String description;
    private Boolean confirmStockWarning = false;
}
