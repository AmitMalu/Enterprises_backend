package com.scs.admin.service.routing;

import com.scs.admin.entities.routing.RoutingAttempt;
import com.scs.admin.util.CommonMethods;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Closes routed attempts whose transaction has become final through a callback (callbacks finish a transaction
 * without passing the status job). It only READS the account's transaction tables; it never changes them.
 * Only rows of routed transactions exist, so with the Routing Engine off this job has nothing to do.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RoutingAttemptReconciler {

    private static final int BATCH = 200;
    private static final String MISSING = "MISSING";

    private final RoutingAttemptRecorder recorder;
    private final CommonMethods commonMethods;

    @PersistenceContext
    private EntityManager em;

    @Scheduled(fixedDelay = 300_000, initialDelay = 120_000)
    public void closeFinishedAttempts() {
        try {
            List<RoutingAttempt> open = pending();
            for (RoutingAttempt a : open) {
                String status = finalStatus(a);
                if (MISSING.equals(status)) {
                    // No transaction row at all after 30 minutes: the transaction was rolled back before any
                    // debit stayed, so the try must not count toward the limits.
                    if (a.getCreatedAt().isBefore(LocalDateTime.now().minusMinutes(30))) {
                        recorder.finished(a.getTransactionRef(), "NOT_PROCESSED", "No transaction was saved");
                    }
                } else if (status != null) {
                    recorder.finished(a.getTransactionRef(), status, null);
                }
            }
        } catch (Exception e) {
            log.error("[ROUTING] Attempt reconciliation failed: {}", e.getMessage());
        }
    }

    List<RoutingAttempt> pending() {
        return em.createQuery("SELECT a FROM RoutingAttempt a WHERE a.status = 'PENDING' "
                        + "AND a.createdAt < :before AND a.createdAt > :after ORDER BY a.id", RoutingAttempt.class)
                .setParameter("before", LocalDateTime.now().minusMinutes(2))
                .setParameter("after", LocalDateTime.now().minusDays(7))
                .setMaxResults(BATCH)
                .getResultList();
    }

    /** The transaction's final status from the account's prepaid / postpaid table, or null while pending. */
    private String finalStatus(RoutingAttempt a) {
        String type = a.getAccountType();
        String ref = a.getTransactionRef();
        if (type == null || ref == null) {
            return null;
        }
        if (ref.startsWith("ORD")) {
            return pgStatus(ref);
        }
        String base = ref.startsWith("TXN") ? ref.substring(3) : ref;
        boolean found = false;
        boolean checked = false;
        for (String wallet : List.of("PREPAID", "POSTPAID")) {
            try {
                String table = commonMethods.getTransactionTable(type, wallet);
                if (table == null || !table.matches("[a-z_]+")) {
                    continue;
                }
                List<?> rows = em.createNativeQuery("SELECT tran_status FROM " + table
                                + " WHERE transaction_id IN (:a, :b) ORDER BY id DESC")
                        .setParameter("a", ref)
                        .setParameter("b", "TXN" + base)
                        .setMaxResults(1)
                        .getResultList();
                checked = true;
                if (!rows.isEmpty()) {
                    found = true;
                }
                if (!rows.isEmpty() && rows.get(0) != null) {
                    String status = RoutingAttemptRecorder.normalize(rows.get(0).toString());
                    if (status != null) {
                        return status;
                    }
                }
            } catch (Exception e) {
                log.debug("[ROUTING] Could not read status of {} from {} wallet: {}", ref, wallet, e.getMessage());
            }
        }
        return checked && !found ? MISSING : null;
    }

    /** Payment-gateway orders keep their status in pg_transaction_mapping (read only). */
    private String pgStatus(String orderId) {
        try {
            List<?> rows = em.createNativeQuery("SELECT status FROM pg_transaction_mapping WHERE order_id = :o")
                    .setParameter("o", orderId)
                    .setMaxResults(1)
                    .getResultList();
            if (rows.isEmpty()) {
                return MISSING;
            }
            return rows.get(0) == null ? null : RoutingAttemptRecorder.normalize(rows.get(0).toString());
        } catch (Exception e) {
            log.debug("[ROUTING] Could not read PG status of {}: {}", orderId, e.getMessage());
            return null;
        }
    }
}
