package com.restaurant.pos.inventory.repository;

import com.restaurant.pos.inventory.domain.StockLedger;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Repository
public interface StockLedgerRepository extends JpaRepository<StockLedger, UUID> {
    
    List<StockLedger> findByWarehouseIdOrderByTransactionDateDesc(UUID warehouseId);

    Page<StockLedger> findByWarehouseIdOrderByTransactionDateDesc(UUID warehouseId, Pageable pageable);
    
    List<StockLedger> findByWarehouseIdAndProductIdOrderByTransactionDateDesc(UUID warehouseId, UUID productId);
    
    List<StockLedger> findByReferenceId(UUID referenceId);

    List<StockLedger> findByReferenceIdAndProductIdAndTransactionTypeInOrderByTransactionDateDesc(
            UUID referenceId, UUID productId, java.util.Collection<String> transactionTypes);

    List<StockLedger> findByReferenceIdAndTransactionTypeIn(UUID referenceId, java.util.Collection<String> transactionTypes);

    List<StockLedger> findByReferenceIdInAndTransactionTypeIn(java.util.Collection<UUID> referenceIds,
                                                              java.util.Collection<String> transactionTypes);

    List<StockLedger> findByClientIdAndOrgIdAndReferenceId(UUID clientId, UUID orgId, UUID referenceId);

    /** Latest movements of the given types for a product in an org (last purchase price lookup). */
    List<StockLedger> findTop20ByOrgIdAndProductIdAndTransactionTypeInOrderByTransactionDateDesc(
            UUID orgId, UUID productId, java.util.Collection<String> transactionTypes);

    /** Movements of one product in an org within a period, oldest first (product cost report). */
    List<StockLedger> findByOrgIdAndProductIdAndTransactionDateBetweenOrderByTransactionDateAsc(
            UUID orgId, UUID productId, LocalDateTime from, LocalDateTime to);

    /** Variants of a product that have ever moved stock in an org. */
    @org.springframework.data.jpa.repository.Query("select distinct l.variantId from StockLedger l "
            + "where l.orgId = :orgId and l.productId = :productId and l.variantId is not null")
    List<UUID> findVariantIds(@org.springframework.data.repository.query.Param("orgId") UUID orgId,
                              @org.springframework.data.repository.query.Param("productId") UUID productId);

    /** Last costed movement of the base product before a date: the cost carried into a report period. */
    java.util.Optional<StockLedger> findFirstByOrgIdAndProductIdAndVariantIdIsNullAndCostAfterIsNotNullAndTransactionDateBeforeOrderByTransactionDateDesc(
            UUID orgId, UUID productId, LocalDateTime before);

    /** The same for one variant. */
    java.util.Optional<StockLedger> findFirstByOrgIdAndProductIdAndVariantIdAndCostAfterIsNotNullAndTransactionDateBeforeOrderByTransactionDateDesc(
            UUID orgId, UUID productId, UUID variantId, LocalDateTime before);

    List<StockLedger> findByClientIdAndOrgIdAndTransactionDateBetweenOrderByTransactionDateAsc(UUID clientId, UUID orgId, LocalDateTime from, LocalDateTime to);
}
