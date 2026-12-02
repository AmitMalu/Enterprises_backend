package com.scs.admin.entities.routing;

import com.scs.admin.entities.SubProducts;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/**
 * An account assigned to a routing. An account has at most one routing per sub-product (the unique key enforces it).
 * account_type is RT, DT, PT, SD or WL; account_id is the hierarchy id (for example SCS-RT-001).
 */
@Getter
@Setter
@Entity
@Table(name = "routing_assignments",
        uniqueConstraints = @UniqueConstraint(name = "uk_routing_assignment",
                columnNames = {"sub_product_id", "account_type", "account_id"}),
        indexes = {
                @Index(name = "idx_routing_assignment_profile", columnList = "profile_id"),
                @Index(name = "idx_routing_assignment_account", columnList = "account_id")
        })
public class RoutingAssignment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "profile_id", nullable = false)
    private RoutingProfile profile;

    /** Kept here too so "one routing per account per sub-product" is enforced by the database. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sub_product_id", nullable = false)
    private SubProducts subProduct;

    @Column(name = "account_type", nullable = false, length = 10)
    private String accountType;

    @Column(name = "account_id", nullable = false, length = 50)
    private String accountId;

    @Column(name = "created_by", length = 150)
    private String createdBy;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;
}
