package com.scs.admin.service.monitoring;

import com.scs.admin.entities.SubProducts;
import com.scs.admin.entities.monitoring.MonitoringRule;
import com.scs.admin.entities.monitoring.MonitoringTxn;
import com.scs.admin.repositories.SubProductsRepository;
import com.scs.admin.repositories.monitoring.MonitoringTxnRepository;
import com.scs.admin.service.monitoring.MonitoringIngestService.IngestResult;
import com.scs.admin.service.monitoring.MonitoringSourceReader.Source;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Every minute: reads new transaction rows (read only), refreshes pending ones, and checks the rules. Runs on its
 * own scheduler thread, apart from any payment, and every step is wrapped: a monitoring problem is logged and never
 * reaches a transaction. Switch it off with monitoring.enabled=false.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TransactionMonitoringScheduler {

    /** Passes of one table per sweep when many rows are waiting. */
    private static final int MAX_PASSES = 10;

    private final MonitoringIngestService ingest;
    private final MonitoringRuleEngine engine;
    private final MonitoringRuleService rules;
    private final MonitoringAlertService alerts;
    private final MonitoringTxnRepository txnRepository;
    private final SubProductsRepository subProductsRepository;

    @Value("${monitoring.enabled:true}")
    private boolean enabled;

    @Value("${monitoring.retention-days:35}")
    private int retentionDays;

    private final AtomicReference<LocalDateTime> lastSweep = new AtomicReference<>();

    public boolean isEnabled() {
        return enabled;
    }

    public LocalDateTime lastSweepAt() {
        return lastSweep.get();
    }

    @Scheduled(fixedDelayString = "${monitoring.scan-interval-ms:60000}", initialDelayString = "${monitoring.initial-delay-ms:45000}")
    public void sweep() {
        if (!enabled) {
            return;
        }
        try {
            rules.createDefaultsOnce();
        } catch (Exception e) {
            log.warn("[MONITORING] Could not create the default rules: {}", e.getMessage());
        }
        List<MonitoringRule> active;
        Map<String, SubProducts> subProducts;
        try {
            active = rules.activeRules();
            subProducts = subProductIndex();
        } catch (Exception e) {
            log.error("[MONITORING] Sweep skipped: {}", e.getMessage());
            return;
        }
        for (Source s : MonitoringSourceReader.SOURCES) {
            try {
                for (int pass = 0; pass < MAX_PASSES; pass++) {
                    IngestResult r = ingest.ingest(s, subProducts);
                    if (!r.fresh().isEmpty()) {
                        engine.onNew(r.fresh(), active, subProducts);
                    }
                    if (!r.changed().isEmpty()) {
                        alerts.autoResolveStuck(r.changed());
                    }
                    if (!r.more()) {
                        break;
                    }
                }
                List<MonitoringTxn> changed = ingest.refreshPending(s);
                if (!changed.isEmpty()) {
                    alerts.autoResolveStuck(changed);
                }
            } catch (Exception e) {
                log.warn("[MONITORING] Could not read {}: {}", s.table(), e.getMessage());
                ingest.recordError(s, e.getMessage());
            }
        }
        try {
            engine.sweep(active, subProducts);
        } catch (Exception e) {
            log.error("[MONITORING] Rule check failed: {}", e.getMessage());
        }
        lastSweep.set(LocalDateTime.now());
    }

    /** Once a day: drop monitoring's own copies older than the retention (alerts are kept). */
    @Scheduled(cron = "${monitoring.cleanup-cron:0 30 3 * * *}")
    @Transactional
    public void cleanup() {
        if (!enabled) {
            return;
        }
        try {
            int n = txnRepository.deleteOlderThan(LocalDateTime.now().minusDays(Math.max(7, retentionDays)));
            if (n > 0) {
                log.info("[MONITORING] Removed {} monitoring rows older than {} days", n, retentionDays);
            }
        } catch (Exception e) {
            log.warn("[MONITORING] Cleanup failed: {}", e.getMessage());
        }
    }

    /** Sub-products by id, code and title (lower case): the transaction tables store either. */
    Map<String, SubProducts> subProductIndex() {
        Map<String, SubProducts> out = new HashMap<>();
        for (SubProducts sp : subProductsRepository.findAll()) {
            if (sp.getSubProductTitle() != null) {
                out.putIfAbsent(sp.getSubProductTitle().trim().toLowerCase(Locale.ROOT), sp);
            }
            if (sp.getSubProductCode() != null) {
                out.putIfAbsent(sp.getSubProductCode().trim().toLowerCase(Locale.ROOT), sp);
            }
            out.put(sp.getId().trim().toLowerCase(Locale.ROOT), sp);
        }
        return out;
    }
}
