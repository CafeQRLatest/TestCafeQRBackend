package com.restaurant.pos.order.domain;

import com.restaurant.pos.common.entity.AuditableEntity;
import jakarta.persistence.*;
import lombok.*;

import java.util.UUID;

/** Orders paid together. Totals are not stored: they are the sum of the member orders. */
@Getter
@Setter
@Entity
@Builder
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode(onlyExplicitlyIncluded = true, callSuper = false)
@Table(name = "bill_groups")
public class BillGroup extends AuditableEntity {

    /** Assigned by the application, so the bill number can be derived from it before saving. */
    @Id
    @EqualsAndHashCode.Include
    private UUID id;

    @Column(name = "client_id")
    private UUID clientId;

    @Column(name = "org_id")
    private UUID orgId;

    @Column(name = "bill_no", nullable = false, length = 40)
    private String billNo;

    @Column(name = "tender_references")
    private String tenderReferences;
}
