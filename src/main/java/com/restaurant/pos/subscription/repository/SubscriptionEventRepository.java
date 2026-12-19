package com.restaurant.pos.subscription.repository;

import com.restaurant.pos.subscription.domain.SubscriptionEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SubscriptionEventRepository extends JpaRepository<SubscriptionEvent, UUID> {

    List<SubscriptionEvent> findByClientIdOrderByEffectiveAtDesc(UUID clientId);

    List<SubscriptionEvent> findByClientIdOrderByEffectiveAtAsc(UUID clientId);

    List<SubscriptionEvent> findByClientIdAndEffectiveAtBetweenOrderByEffectiveAtAsc(
            UUID clientId, LocalDateTime from, LocalDateTime to);

    List<SubscriptionEvent> findByEventTypeAndEffectiveAtBetweenOrderByEffectiveAtAsc(
            String eventType, LocalDateTime from, LocalDateTime to);

    List<SubscriptionEvent> findByEffectiveAtBetweenOrderByEffectiveAtAsc(LocalDateTime from, LocalDateTime to);

    List<SubscriptionEvent> findByEffectiveAtGreaterThanEqualAndEffectiveAtLessThanOrderByEffectiveAtAsc(
            LocalDateTime from, LocalDateTime to);

    boolean existsByPaymentId(UUID paymentId);

    Optional<SubscriptionEvent> findFirstByPaymentId(UUID paymentId);

    @Query("""
            SELECT e FROM SubscriptionEvent e
            JOIN Client c ON c.id = e.clientId
            WHERE e.effectiveAt >= :from
              AND e.effectiveAt <= :to
              AND UPPER(COALESCE(c.accountType, 'UNPAID')) <> 'COMPANY_LEDGER'
              AND (:includeTest = true OR c.isInternalTest = false)
            ORDER BY e.effectiveAt ASC, e.createdAt ASC
            """)
    List<SubscriptionEvent> findFinOpsEventsBetween(
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to,
            @Param("includeTest") boolean includeTest);

    @Query("""
            SELECT e FROM SubscriptionEvent e
            JOIN Client c ON c.id = e.clientId
            WHERE e.effectiveAt >= :since
              AND UPPER(COALESCE(c.accountType, 'UNPAID')) <> 'COMPANY_LEDGER'
              AND (:includeTest = true OR c.isInternalTest = false)
            ORDER BY e.effectiveAt ASC, e.createdAt ASC
            """)
    List<SubscriptionEvent> findFinOpsEventsSince(
            @Param("since") LocalDateTime since,
            @Param("includeTest") boolean includeTest);

    @Query("""
            SELECT e FROM SubscriptionEvent e
            JOIN Client c ON c.id = e.clientId
            WHERE UPPER(COALESCE(c.accountType, 'UNPAID')) <> 'COMPANY_LEDGER'
              AND (:includeTest = true OR c.isInternalTest = false)
            ORDER BY e.effectiveAt ASC, e.createdAt ASC
            """)
    List<SubscriptionEvent> findAllFinOpsEvents(@Param("includeTest") boolean includeTest);
}
