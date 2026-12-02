package com.scs.admin.entities.routing;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * One try of one vendor for one transaction, written by the routing engine (Step 2 onward).
 * It is also the source for the daily / monthly / yearly limits, so routing never reads or changes the existing
 * transaction tables.
 */
@Getter
@Setter
@Entity
@Table(name = "routing_attempts",
        indexes = {
                @Index(name = "idx_routing_attempt_created", columnList = "created_at"),
                @Index(name = "idx_routing_attempt_limit", columnList = "profile_id, vendor_id, created_at"),
                @Index(name = "idx_routing_attempt_txn", columnList = "transaction_ref")
        })
public class RoutingAttempt {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "transaction_ref", length = 100)
    private String transactionRef;

    @Column(name = "sub_product_id", length = 10)
    private String subProductId;

    @Column(name = "account_type", length = 10)
    private String accountType;

    @Column(name = "account_id", length = 50)
    private String accountId;

    @Column(name = "profile_id")
    private Long profileId;

    @Column(name = "vendor_id", length = 50)
    private String vendorId;

    @Column(name = "vendor_name", length = 150)
    private String vendorName;

    @Column(name = "attempt_no")
    private Integer attemptNo;

    @Column(name = "amount", precision = 15, scale = 2)
    private BigDecimal amount;

    /** PENDING, SUCCESS, FAILED or NOT_PROCESSED. */
    @Column(name = "status", length = 20)
    private String status;

    /** true = the old Vendor Routing was used (engine off, no routing, or a fallback). */
    @Column(name = "used_default", nullable = false)
    private Boolean usedDefault = false;

    @Column(name = "message", length = 500)
    private String message;
}
