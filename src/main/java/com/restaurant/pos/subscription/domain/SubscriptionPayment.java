package com.restaurant.pos.subscription.domain;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "subscription_payments")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SubscriptionPayment {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "client_id", nullable = false)
    private UUID clientId;

    @Column(name = "org_id")
    private UUID orgId;

    @Column(name = "payment_id", unique = true, nullable = false)
    private String paymentId;

    @Column(name = "order_id", nullable = false)
    private String orderId;

    private long amount;

    @Builder.Default
    private String currency = "INR";

    @Column(name = "payment_method")
    private String paymentMethod;

    @Column(name = "description")
    private String description;

    @Column(name = "billing_cycle")
    private String billingCycle;

    @Builder.Default
    @Column(name = "status")
    private String status = "PAID";

    @Builder.Default
    @Column(name = "revenue_type", length = 30, nullable = false)
    private String revenueType = "SUBSCRIPTION";

    @Builder.Default
    @Column(name = "recurring_amount_paise", nullable = false)
    private long recurringAmountPaise = 0L;

    @Builder.Default
    @Column(name = "one_time_amount_paise", nullable = false)
    private long oneTimeAmountPaise = 0L;

    @Column(name = "period_start")
    private LocalDateTime periodStart;

    @Column(name = "period_end")
    private LocalDateTime periodEnd;

    @Column(name = "due_date")
    private LocalDateTime dueDate;

    @Column(name = "source_hardware_order_id")
    private UUID sourceHardwareOrderId;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
        if (currency == null || currency.isBlank()) {
            currency = "INR";
        }
        if (revenueType == null || revenueType.isBlank()) {
            revenueType = "SUBSCRIPTION";
        }
        if (status == null || status.isBlank()) {
            status = "PAID";
        }
    }
}
