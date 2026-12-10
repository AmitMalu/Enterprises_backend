package com.scs.admin.entities.monitoring;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Monitoring's own copy of one main transaction row (TXN...) from an account transaction table. Filled by the
 * monitoring scanner, which only reads the transaction tables. The rules run on this table, so they never put load
 * on the transaction tables.
 */
@Getter
@Setter
@Entity
@Table(name = "monitoring_transactions",
        uniqueConstraints = @UniqueConstraint(name = "uk_mon_txn_source", columnNames = {"source_table", "source_row_id"}),
        indexes = {
                @Index(name = "idx_mon_txn_time", columnList = "occurred_at"),
                @Index(name = "idx_mon_txn_account", columnList = "account_type, account_id, occurred_at"),
                @Index(name = "idx_mon_txn_status", columnList = "status, occurred_at"),
                @Index(name = "idx_mon_txn_ref", columnList = "source_table, transaction_ref")
        })
public class MonitoringTxn {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "source_table", length = 80, nullable = false)
    private String sourceTable;

    @Column(name = "source_row_id", nullable = false)
    private Long sourceRowId;

    @Column(name = "account_type", length = 10, nullable = false)
    private String accountType;

    @Column(name = "account_id", length = 50)
    private String accountId;

    /** PREPAID or POSTPAID */
    @Column(name = "wallet", length = 10)
    private String wallet;

    @Column(name = "transaction_ref", length = 100)
    private String transactionRef;

    @Column(name = "sub_product_id", length = 10)
    private String subProductId;

    /** As written in the transaction table (title or code). */
    @Column(name = "sub_product_name", length = 150)
    private String subProductName;

    @Column(name = "service", length = 50)
    private String service;

    /** DEBIT, CREDIT or "-" */
    @Column(name = "direction", length = 10)
    private String direction;

    @Column(name = "amount", precision = 15, scale = 2)
    private BigDecimal amount;

    /** SUCCESS, FAILED or PENDING */
    @Column(name = "status", length = 20, nullable = false)
    private String status;

    @Column(name = "raw_status", length = 30)
    private String rawStatus;

    @Column(name = "occurred_at", nullable = false)
    private LocalDateTime occurredAt;

    @Column(name = "first_seen_at", nullable = false)
    private LocalDateTime firstSeenAt = LocalDateTime.now();

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
