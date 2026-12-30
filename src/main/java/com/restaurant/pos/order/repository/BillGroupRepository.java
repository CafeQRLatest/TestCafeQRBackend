package com.restaurant.pos.order.repository;

import com.restaurant.pos.order.domain.BillGroup;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface BillGroupRepository extends JpaRepository<BillGroup, UUID> {

    Optional<BillGroup> findByIdAndClientId(UUID id, UUID clientId);

    boolean existsByClientIdAndOrgIdAndBillNo(UUID clientId, UUID orgId, String billNo);
}
