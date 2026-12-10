package com.scs.admin.repositories.monitoring;

import com.scs.admin.entities.monitoring.MonitoringTxn;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface MonitoringTxnRepository extends JpaRepository<MonitoringTxn, Long> {

    @Query("SELECT t.sourceRowId FROM MonitoringTxn t WHERE t.sourceTable = :table AND t.sourceRowId > :after")
    List<Long> sourceIdsAfter(@Param("table") String table, @Param("after") Long after);

    @Query("SELECT t FROM MonitoringTxn t WHERE t.sourceTable = :table AND t.status = 'PENDING' "
            + "AND t.occurredAt >= :since ORDER BY t.id")
    List<MonitoringTxn> pending(@Param("table") String table, @Param("since") LocalDateTime since, Pageable page);

    /** Rows of [subProductId, subProductName, status, count, amount] since the time given. */
    @Query("SELECT t.subProductId, MAX(t.subProductName), t.status, COUNT(t), SUM(t.amount) FROM MonitoringTxn t "
            + "WHERE t.occurredAt >= :since GROUP BY t.subProductId, t.status")
    List<Object[]> summarySince(@Param("since") LocalDateTime since);

    List<MonitoringTxn> findBySourceTableAndTransactionRefIn(String sourceTable, java.util.Collection<String> refs);

    @Modifying
    @Query("DELETE FROM MonitoringTxn t WHERE t.occurredAt < :before")
    int deleteOlderThan(@Param("before") LocalDateTime before);
}
