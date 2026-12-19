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
@Table(name = "subscription_events")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SubscriptionEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "client_id", nullable = false)
    private UUID clientId;

    @Column(name = "org_id")
    private UUID orgId;

    @Column(name = "event_type", length = 40, nullable = false)
    private String eventType;

    @Builder.Default
    @Column(name = "previous_mrr_paise", nullable = false)
    private long previousMrrPaise = 0L;

    @Builder.Default
    @Column(name = "new_mrr_paise", nullable = false)
    private long newMrrPaise = 0L;

    @Builder.Default
    @Column(name = "mrr_delta_paise", nullable = false)
    private long mrrDeltaPaise = 0L;

    @Builder.Default
    @Column(name = "currency", length = 10, nullable = false)
    private String currency = "INR";

    @Column(name = "payment_id")
    private UUID paymentId;

    @Column(name = "notes", columnDefinition = "TEXT")
    private String notes;

    @Column(name = "effective_at", nullable = false)
    private LocalDateTime effectiveAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) {
            createdAt = now;
        }
        if (effectiveAt == null) {
            effectiveAt = now;
        }
        if (currency == null || currency.isBlank()) {
            currency = "INR";
        }
    }
}
