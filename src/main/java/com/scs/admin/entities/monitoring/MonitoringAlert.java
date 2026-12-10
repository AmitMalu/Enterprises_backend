package com.scs.admin.entities.monitoring;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * A flagged transaction or pattern: the review work queue and the evidence trail (who reviewed it, what was
 * decided, when). Rule name and account name are copied in, so the alert stays readable if the rule changes.
 */
@Getter
@Setter
@Entity
@Table(name = "monitoring_alerts",
        indexes = {
                @Index(name = "idx_mon_alert_status", columnList = "status, created_at"),
                @Index(name = "idx_mon_alert_created", columnList = "created_at"),
                @Index(name = "idx_mon_alert_rule_acct", columnList = "rule_id, account_type, account_id, created_at"),
                @Index(name = "idx_mon_alert_dedup", columnList = "dedup_key"),
                @Index(name = "idx_mon_alert_txn", columnList = "monitoring_txn_id")
        })
public class MonitoringAlert {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "rule_id")
    private Long ruleId;

    @Column(name = "rule_name", length = 150)
    private String ruleName;

    @Enumerated(EnumType.STRING)
    @Column(name = "rule_type", length = 30)
    private MonitoringRuleType ruleType;

    @Enumerated(EnumType.STRING)
    @Column(name = "severity", length = 20, nullable = false)
    private AlertSeverity severity;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20, nullable = false)
    private AlertStatus status = AlertStatus.OPEN;

    @Column(name = "account_type", length = 10)
    private String accountType;

    @Column(name = "account_id", length = 50)
    private String accountId;

    @Column(name = "account_name", length = 200)
    private String accountName;

    @Column(name = "sub_product_id", length = 10)
    private String subProductId;

    @Column(name = "sub_product_title", length = 150)
    private String subProductTitle;

    @Column(name = "transaction_ref", length = 100)
    private String transactionRef;

    @Column(name = "monitoring_txn_id")
    private Long monitoringTxnId;

    @Column(name = "amount", precision = 15, scale = 2)
    private BigDecimal amount;

    @Column(name = "message", length = 500, nullable = false)
    private String message;

    /** Stops the same alert being raised twice. */
    @Column(name = "dedup_key", length = 200)
    private String dedupKey;

    @Column(name = "acknowledged_by", length = 150)
    private String acknowledgedBy;

    @Column(name = "acknowledged_at")
    private LocalDateTime acknowledgedAt;

    @Column(name = "resolved_by", length = 150)
    private String resolvedBy;

    @Column(name = "resolved_at")
    private LocalDateTime resolvedAt;

    @Column(name = "resolution_notes", length = 1000)
    private String resolutionNotes;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();
}
