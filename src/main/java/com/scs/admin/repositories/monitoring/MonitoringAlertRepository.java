package com.scs.admin.repositories.monitoring;

import com.scs.admin.entities.monitoring.AlertSeverity;
import com.scs.admin.entities.monitoring.AlertStatus;
import com.scs.admin.entities.monitoring.MonitoringAlert;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

public interface MonitoringAlertRepository extends JpaRepository<MonitoringAlert, Long> {

    @Query("SELECT a FROM MonitoringAlert a WHERE a.status IN :statuses "
            + "AND (:severity IS NULL OR a.severity = :severity) AND (:ruleId IS NULL OR a.ruleId = :ruleId) "
            + "AND (:accountType IS NULL OR a.accountType = :accountType) "
            + "AND (:accountId IS NULL OR a.accountId = :accountId) "
            + "AND (:subProductId IS NULL OR a.subProductId = :subProductId) "
            + "AND (:from IS NULL OR a.createdAt >= :from) AND (:to IS NULL OR a.createdAt < :to) "
            + "ORDER BY a.id DESC")
    Page<MonitoringAlert> search(@Param("statuses") Collection<AlertStatus> statuses, @Param("severity") AlertSeverity severity,
                                 @Param("ruleId") Long ruleId, @Param("accountType") String accountType,
                                 @Param("accountId") String accountId, @Param("subProductId") String subProductId,
                                 @Param("from") LocalDateTime from, @Param("to") LocalDateTime to, Pageable page);

    boolean existsByDedupKey(String dedupKey);

    boolean existsByRuleIdAndAccountTypeAndAccountIdAndCreatedAtAfter(Long ruleId, String accountType,
                                                                       String accountId, LocalDateTime after);

    long countByStatusIn(Collection<AlertStatus> statuses);

    long countByStatusInAndSeverity(Collection<AlertStatus> statuses, AlertSeverity severity);

    @Query("SELECT a FROM MonitoringAlert a WHERE a.monitoringTxnId IN :txnIds AND a.ruleType = "
            + "com.scs.admin.entities.monitoring.MonitoringRuleType.STUCK_PENDING AND a.status IN :statuses")
    List<MonitoringAlert> openStuckFor(@Param("txnIds") Collection<Long> txnIds,
                                       @Param("statuses") Collection<AlertStatus> statuses);

    /** Rows of [accountType, accountId, accountName, count] of open alerts, most first. */
    @Query("SELECT a.accountType, a.accountId, MAX(a.accountName), COUNT(a) FROM MonitoringAlert a "
            + "WHERE a.status IN :statuses AND a.accountId IS NOT NULL "
            + "GROUP BY a.accountType, a.accountId ORDER BY COUNT(a) DESC")
    List<Object[]> openByAccount(@Param("statuses") Collection<AlertStatus> statuses, Pageable page);
}
