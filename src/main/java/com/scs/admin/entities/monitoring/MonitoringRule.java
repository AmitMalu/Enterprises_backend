package com.scs.admin.entities.monitoring;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * A monitoring rule the admin can change without a redeploy. Which numbers are used depends on the type
 * (see MonitoringRuleType). Scope: empty sub-products / account types = all.
 */
@Getter
@Setter
@Entity
@Table(name = "monitoring_rules")
public class MonitoringRule {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "name", length = 150, nullable = false)
    private String name;

    @Column(name = "description", length = 500)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "rule_type", length = 30, nullable = false)
    private MonitoringRuleType ruleType;

    @Enumerated(EnumType.STRING)
    @Column(name = "severity", length = 20, nullable = false)
    private AlertSeverity severity;

    @Column(name = "active", nullable = false)
    private Boolean active = true;

    /** Comma-separated sub-product ids; empty = every sub-product. */
    @Column(name = "sub_products", length = 500)
    private String subProducts;

    /** Comma-separated RT, DT, PT, SD, WL; empty = every account type. */
    @Column(name = "account_types", length = 100)
    private String accountTypes;

    @Column(name = "min_amount", precision = 15, scale = 2)
    private BigDecimal minAmount;

    @Column(name = "max_amount", precision = 15, scale = 2)
    private BigDecimal maxAmount;

    @Column(name = "window_minutes")
    private Integer windowMinutes;

    @Column(name = "max_count")
    private Integer maxCount;

    @Column(name = "stuck_minutes")
    private Integer stuckMinutes;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "created_by", length = 150)
    private String createdBy;

    @Column(name = "updated_by", length = 150)
    private String updatedBy;
}
