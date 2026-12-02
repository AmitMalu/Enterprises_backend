package com.scs.admin.entities.routing;

import com.scs.admin.entities.SubProducts;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * One routing for a sub-product: its vendors in order, with limits and retry settings.
 * Accounts (retailer, distributor, partner, super distributor, white label) are assigned to a routing.
 */
@Getter
@Setter
@Entity
@Table(name = "routing_profiles",
        uniqueConstraints = @UniqueConstraint(name = "uk_routing_profile_name", columnNames = {"sub_product_id", "name"}))
public class RoutingProfile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sub_product_id", nullable = false)
    private SubProducts subProduct;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "status", nullable = false)
    private Boolean status = true;

    /** Retries on the same vendor before moving to the next one. */
    @Column(name = "retry_count", nullable = false)
    private Integer retryCount = 3;

    /** Seconds to wait between attempts. */
    @Column(name = "retry_wait_seconds", nullable = false)
    private Integer retryWaitSeconds = 3;

    @OneToMany(mappedBy = "profile", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("priority ASC")
    private List<RoutingProfileVendor> vendors = new ArrayList<>();

    @Column(name = "created_by", length = 150)
    private String createdBy;

    @Column(name = "updated_by", length = 150)
    private String updatedBy;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    public void addVendor(RoutingProfileVendor v) {
        vendors.add(v);
        v.setProfile(this);
    }
}
