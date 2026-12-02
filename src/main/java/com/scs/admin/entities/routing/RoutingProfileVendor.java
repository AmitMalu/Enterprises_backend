package com.scs.admin.entities.routing;

import com.scs.admin.entities.vendor.Vendors;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

/**
 * A vendor inside a routing: its place in the order (1 = first, required), whether it is switched on, and its
 * limits. An empty limit means no limit. Limits are for this vendor in this routing, all accounts together.
 */
@Getter
@Setter
@Entity
@Table(name = "routing_profile_vendors",
        indexes = @Index(name = "idx_routing_profile_vendor_profile", columnList = "profile_id"))
public class RoutingProfileVendor {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "profile_id", nullable = false)
    private RoutingProfile profile;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "vendor_id", nullable = false)
    private Vendors vendor;

    @Column(name = "priority", nullable = false)
    private Integer priority;

    @Column(name = "enabled", nullable = false)
    private Boolean enabled = true;

    @Column(name = "min_amount", precision = 15, scale = 2)
    private BigDecimal minAmount;

    @Column(name = "max_amount", precision = 15, scale = 2)
    private BigDecimal maxAmount;

    @Column(name = "daily_transaction_limit")
    private Integer dailyTransactionLimit;

    @Column(name = "daily_amount_limit", precision = 15, scale = 2)
    private BigDecimal dailyAmountLimit;

    @Column(name = "monthly_transaction_limit")
    private Integer monthlyTransactionLimit;

    @Column(name = "monthly_amount_limit", precision = 15, scale = 2)
    private BigDecimal monthlyAmountLimit;

    @Column(name = "yearly_transaction_limit")
    private Integer yearlyTransactionLimit;

    @Column(name = "yearly_amount_limit", precision = 15, scale = 2)
    private BigDecimal yearlyAmountLimit;
}
