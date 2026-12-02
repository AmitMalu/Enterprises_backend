package com.scs.admin.entities.routing;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** Who changed what in Payment Vendor Routing: every create, edit, delete, assignment and switch change. */
@Getter
@Setter
@Entity
@Table(name = "routing_audit",
        indexes = @Index(name = "idx_routing_audit_profile", columnList = "profile_id"))
public class RoutingAudit {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "profile_id")
    private Long profileId;

    @Column(name = "sub_product_id", length = 10)
    private String subProductId;

    @Column(name = "action", nullable = false, length = 50)
    private String action;

    @Column(name = "actor", length = 150)
    private String actor;

    @Column(name = "details", columnDefinition = "TEXT")
    private String details;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();
}
