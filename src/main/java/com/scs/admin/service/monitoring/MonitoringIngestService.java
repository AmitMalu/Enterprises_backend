package com.scs.admin.service.monitoring;

import com.scs.admin.entities.SubProducts;
import com.scs.admin.entities.monitoring.MonitoringScanState;
import com.scs.admin.entities.monitoring.MonitoringTxn;
import com.scs.admin.repositories.monitoring.MonitoringScanStateRepository;
import com.scs.admin.repositories.monitoring.MonitoringTxnRepository;
import com.scs.admin.service.monitoring.MonitoringSourceReader.Row;
import com.scs.admin.service.monitoring.MonitoringSourceReader.Source;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

/**
 * Copies new main transaction rows (transaction id starting with TXN; not the charge, GST, commission or reversal
 * rows) from one account transaction table into monitoring_transactions, and refreshes the status of rows that
 * are still pending. The transaction tables are only read (MonitoringSourceReader).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MonitoringIngestService {

    /** Rows re-read below the last id each time, so a row committed late (lower id) is not missed. */
    static final int OVERLAP = 200;
    static final int BATCH = 2000;
    /** Pending rows older than this are no longer re-checked. */
    static final int PENDING_LOOKBACK_DAYS = 3;

    private final MonitoringSourceReader reader;
    private final MonitoringTxnRepository txnRepository;
    private final MonitoringScanStateRepository stateRepository;

    /**
     * Reads one batch of new rows of this table. The first time a table is seen it starts at its current last row,
     * so only transactions made after monitoring is installed are read (no heavy read of the history).
     *
     * @return the new rows saved, and whether more rows are waiting
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public IngestResult ingest(Source s, Map<String, SubProducts> subProducts) {
        MonitoringScanState state = stateRepository.findById(s.table()).orElse(null);
        if (state == null) {
            state = new MonitoringScanState();
            state.setSourceTable(s.table());
            state.setLastId(reader.maxId(s));
            state.setStartId(state.getLastId());
            state.setLastRunAt(LocalDateTime.now());
            stateRepository.save(state);
            log.info("[MONITORING] Started watching {} from row id {}", s.table(), state.getLastId());
            return new IngestResult(List.of(), List.of(), false);
        }
        long floor = state.getStartId() == null ? 0 : state.getStartId();
        long from = Math.max(floor, state.getLastId() - OVERLAP);
        List<Row> rows = reader.rowsAfter(s, from, BATCH);
        Set<Long> known = new HashSet<>(txnRepository.sourceIdsAfter(s.table(), from));
        long max = state.getLastId();
        List<MonitoringTxn> fresh = new ArrayList<>();
        Set<String> reversed = new HashSet<>();
        for (Row r : rows) {
            max = Math.max(max, r.id());
            String reversalOf = reversalOf(r);
            if (reversalOf != null) {
                reversed.add(reversalOf);
            }
            if (known.contains(r.id()) || !isMainRow(r)) {
                continue;
            }
            fresh.add(toTxn(s, r, subProducts));
        }
        if (!fresh.isEmpty()) {
            txnRepository.saveAll(fresh);
        }
        // A reversal row (REVTXN...) means the original transaction failed and was refunded, even when its own
        // row still says PENDING.
        List<MonitoringTxn> changed = new ArrayList<>();
        if (!reversed.isEmpty()) {
            for (MonitoringTxn t : txnRepository.findBySourceTableAndTransactionRefIn(s.table(), reversed)) {
                if (!"FAILED".equals(t.getStatus())) {
                    t.setStatus("FAILED");
                    t.setRawStatus("REVERSED");
                    t.setUpdatedAt(LocalDateTime.now());
                    changed.add(t);
                }
            }
            txnRepository.saveAll(changed);
        }
        state.setLastId(max);
        state.setLastRunAt(LocalDateTime.now());
        state.setLastError(null);
        state.setRowsAdded((state.getRowsAdded() == null ? 0 : state.getRowsAdded()) + fresh.size());
        stateRepository.save(state);
        // A full batch beyond the overlap means more rows may be waiting.
        return new IngestResult(fresh, changed, rows.size() >= BATCH);
    }

    /** Re-reads the status of this table's pending rows; returns the rows whose status changed. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public List<MonitoringTxn> refreshPending(Source s) {
        List<MonitoringTxn> pending = txnRepository.pending(s.table(),
                LocalDateTime.now().minusDays(PENDING_LOOKBACK_DAYS), PageRequest.of(0, BATCH));
        if (pending.isEmpty()) {
            return List.of();
        }
        Map<Long, String> now = reader.statuses(s, pending.stream().map(MonitoringTxn::getSourceRowId).toList());
        List<MonitoringTxn> changed = new ArrayList<>();
        for (MonitoringTxn t : pending) {
            String raw = now.get(t.getSourceRowId());
            if (raw == null) {
                continue;
            }
            String status = normalize(raw);
            if (!status.equals(t.getStatus()) && !"REVERSED".equals(t.getRawStatus())) {
                t.setStatus(status);
                t.setRawStatus(cut(raw, 30));
                t.setUpdatedAt(LocalDateTime.now());
                changed.add(t);
            }
        }
        if (!changed.isEmpty()) {
            txnRepository.saveAll(changed);
        }
        return changed;
    }

    /** Saves the last error of a table so the dashboard can show it. Never throws. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordError(Source s, String message) {
        try {
            MonitoringScanState state = stateRepository.findById(s.table()).orElseGet(() -> {
                MonitoringScanState n = new MonitoringScanState();
                n.setSourceTable(s.table());
                return n;
            });
            state.setLastRunAt(LocalDateTime.now());
            state.setLastError(cut(message == null ? "error" : message, 500));
            stateRepository.save(state);
        } catch (Exception e) {
            log.warn("[MONITORING] Could not save the scan error of {}: {}", s.table(), e.getMessage());
        }
    }

    public record IngestResult(List<MonitoringTxn> fresh, List<MonitoringTxn> changed, boolean more) {
    }

    // ---- helpers ----

    /** The main row of a transaction. Charge (CHG), GST, commission (COM), TDS and reversal (REV) rows are left out. */
    static boolean isMainRow(Row r) {
        String id = r.transactionId();
        if (id == null || !id.toUpperCase(Locale.ROOT).startsWith("TXN")) {
            return false;
        }
        String action = r.action() == null ? "" : r.action().toLowerCase(Locale.ROOT);
        return !action.contains("(charge)") && !action.contains("(gst)") && !action.contains("(tds)")
                && !action.contains("(commission)");
    }

    /** For a reversal row (REVTXN...): the transaction id it reverses (TXN...); otherwise null. */
    static String reversalOf(Row r) {
        String id = r.transactionId();
        if (id != null && id.toUpperCase(Locale.ROOT).startsWith("REVTXN")) {
            return id.substring(3);
        }
        return null;
    }

    /** SUCCESS, FAILED or PENDING. */
    static String normalize(String raw) {
        String s = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (s.startsWith("SUCCESS") || s.equals("COMPLETED") || s.equals("APPROVED")) {
            return "SUCCESS";
        }
        if (s.startsWith("FAIL") || s.startsWith("REFUND") || s.startsWith("REVERS") || s.equals("REJECTED")
                || s.equals("CANCELLED") || s.equals("DECLINED")) {
            return "FAILED";
        }
        return "PENDING";
    }

    static String direction(Row r) {
        String action = r.action() == null ? "" : r.action().toLowerCase(Locale.ROOT);
        if (action.startsWith("deduct")) {
            return "DEBIT";
        }
        if (action.startsWith("add")) {
            return "CREDIT";
        }
        String service = r.service() == null ? "" : r.service().trim().toUpperCase(Locale.ROOT);
        return service.equals("DEBIT") || service.equals("CREDIT") ? service : "-";
    }

    private static MonitoringTxn toTxn(Source s, Row r, Map<String, SubProducts> subProducts) {
        MonitoringTxn t = new MonitoringTxn();
        t.setSourceTable(s.table());
        t.setSourceRowId(r.id());
        t.setAccountType(s.accountType());
        t.setAccountId(cut(r.accountId(), 50));
        t.setWallet(s.wallet());
        t.setTransactionRef(cut(r.transactionId(), 100));
        SubProducts sp = r.subProduct() == null ? null
                : subProducts.get(r.subProduct().trim().toLowerCase(Locale.ROOT));
        t.setSubProductId(sp == null ? null : sp.getId());
        t.setSubProductName(cut(r.subProduct(), 150));
        t.setService(cut(r.service(), 50));
        t.setDirection(direction(r));
        t.setAmount(r.amount());
        t.setStatus(normalize(r.status()));
        t.setRawStatus(cut(r.status(), 30));
        t.setOccurredAt(r.occurredAt());
        return t;
    }

    static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
