package com.restaurant.pos.subscription.repository;

import com.restaurant.pos.subscription.domain.SubscriptionPayment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SubscriptionPaymentRepository extends JpaRepository<SubscriptionPayment, UUID> {
    Optional<SubscriptionPayment> findByPaymentId(String paymentId);
    List<SubscriptionPayment> findByClientId(UUID clientId);
    List<SubscriptionPayment> findByOrgId(UUID orgId);
    List<SubscriptionPayment> findAllByOrderByCreatedAtDesc();

    Optional<SubscriptionPayment> findBySourceHardwareOrderId(UUID sourceHardwareOrderId);

    boolean existsBySourceHardwareOrderId(UUID sourceHardwareOrderId);

    @Query("""
            SELECT sp FROM SubscriptionPayment sp
            JOIN Client c ON c.id = sp.clientId
            WHERE UPPER(COALESCE(c.accountType, 'UNPAID')) <> 'COMPANY_LEDGER'
              AND (:includeTest = true OR c.isInternalTest = false)
            ORDER BY sp.createdAt DESC
            """)
    List<SubscriptionPayment> findAllFinOpsPayments(@Param("includeTest") boolean includeTest);

    @Query("""
            SELECT sp FROM SubscriptionPayment sp
            WHERE sp.clientId = :clientId
              AND (sp.status IS NULL OR UPPER(sp.status) = 'PAID')
            ORDER BY sp.createdAt DESC
            """)
    List<SubscriptionPayment> findPaidByClientId(@Param("clientId") UUID clientId);

    @Query("""
            SELECT COUNT(sp.id) > 0 FROM SubscriptionPayment sp
            WHERE sp.clientId = :clientId
              AND (sp.status IS NULL OR UPPER(sp.status) = 'PAID')
              AND sp.amount > 0
            """)
    boolean existsPaidByClientId(@Param("clientId") UUID clientId);

    @Query("""
            SELECT sp FROM SubscriptionPayment sp
            JOIN Client c ON c.id = sp.clientId
            WHERE UPPER(COALESCE(sp.status, '')) = 'PENDING'
              AND UPPER(COALESCE(c.accountType, 'UNPAID')) <> 'COMPANY_LEDGER'
              AND (:includeTest = true OR c.isInternalTest = false)
            ORDER BY COALESCE(sp.dueDate, sp.createdAt) ASC
            """)
    List<SubscriptionPayment> findPendingInvoices(@Param("includeTest") boolean includeTest);

    @Query("""
            SELECT sp FROM SubscriptionPayment sp
            JOIN Client c ON c.id = sp.clientId
            WHERE (sp.status IS NULL OR UPPER(sp.status) = 'PAID')
              AND sp.recurringAmountPaise > 0
              AND UPPER(COALESCE(c.accountType, 'UNPAID')) <> 'COMPANY_LEDGER'
              AND (:includeTest = true OR c.isInternalTest = false)
            ORDER BY sp.createdAt ASC
            """)
    List<SubscriptionPayment> findPaidRecurringFinOpsPayments(@Param("includeTest") boolean includeTest);
}
