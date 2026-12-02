package com.scs.admin.entities.routing;

import com.scs.admin.entities.SubProducts;
import com.scs.admin.entities.vendor.Vendors;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

/**
 * Which vendors may serve which sub-product. The routing form only offers vendors linked here.
 * Part of Payment Vendor Routing; on its own it does not change how a transaction picks a vendor.
 */
@Getter
@Setter
@Entity
@Table(name = "routing_product_vendors",
        uniqueConstraints = @UniqueConstraint(name = "uk_routing_product_vendor", columnNames = {"sub_product_id", "vendor_id"}))
public class RoutingProductVendor {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sub_product_id", nullable = false)
    private SubProducts subProduct;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "vendor_id", nullable = false)
    private Vendors vendor;

    @Column(name = "enabled", nullable = false)
    private Boolean enabled = true;

    @Column(name = "created_by", length = 150)
    private String createdBy;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
