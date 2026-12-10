package com.scs.admin.service.monitoring;

import com.scs.admin.dto.monitoring.MonitoringDtos.AlertDto;
import com.scs.admin.dto.monitoring.MonitoringDtos.PageResult;
import com.scs.admin.entities.monitoring.*;
import com.scs.admin.repositories.monitoring.MonitoringAlertRepository;
import com.scs.admin.service.routing.RoutingAccountDirectory;
import com.scs.admin.service.routing.RoutingActor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Raises, lists and closes monitoring alerts. Alerts only record and flag: nothing here holds, blocks, reverses or
 * otherwise changes a transaction or a wallet.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MonitoringAlertService {

    public static final List<AlertStatus> OPEN_STATUSES = List.of(AlertStatus.OPEN, AlertStatus.ACKNOWLEDGED);

    private final MonitoringAlertRepository repository;
    private final RoutingAccountDirectory accounts;

    /** What the rules engine wants to raise. */
    public record NewAlert(MonitoringRule rule, String accountType, String accountId, String subProductId,
                           String subProductTitle, String transactionRef, Long monitoringTxnId, BigDecimal amount,
                           String message, String dedupKey) {
    }

    /** Saves the alert unless one with the same dedup key exists. Never throws. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean raise(NewAlert n) {
        try {
            if (n.dedupKey() != null && repository.existsByDedupKey(n.dedupKey())) {
                return false;
            }
            MonitoringAlert a = new MonitoringAlert();
            a.setRuleId(n.rule().getId());
            a.setRuleName(n.rule().getName());
            a.setRuleType(n.rule().getRuleType());
            a.setSeverity(n.rule().getSeverity());
            a.setStatus(AlertStatus.OPEN);
            a.setAccountType(n.accountType());
            a.setAccountId(n.accountId());
            a.setAccountName(accountName(n.accountType(), n.accountId()));
            a.setSubProductId(n.subProductId());
            a.setSubProductTitle(MonitoringIngestService.cut(n.subProductTitle(), 150));
            a.setTransactionRef(n.transactionRef());
            a.setMonitoringTxnId(n.monitoringTxnId());
            a.setAmount(n.amount());
            a.setMessage(MonitoringIngestService.cut(n.message(), 500));
            a.setDedupKey(MonitoringIngestService.cut(n.dedupKey(), 200));
            repository.save(a);
            log.info("[MONITORING] Alert {} ({}) for {} {}: {}", a.getId(), a.getSeverity(), n.accountType(),
                    n.accountId(), a.getMessage());
            return true;
        } catch (Exception e) {
            log.error("[MONITORING] Could not save an alert of rule {}: {}", n.rule().getId(), e.getMessage());
            return false;
        }
    }

    /** True when this rule already raised an alert for this account after the given time. */
    @Transactional(readOnly = true)
    public boolean raisedSince(Long ruleId, String accountType, String accountId, LocalDateTime since) {
        return repository.existsByRuleIdAndAccountTypeAndAccountIdAndCreatedAtAfter(ruleId, accountType, accountId, since);
    }

    /** Closes open "stuck pending" alerts whose transaction now has a final status. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int autoResolveStuck(List<MonitoringTxn> changed) {
        try {
            Map<Long, MonitoringTxn> finals = new HashMap<>();
            for (MonitoringTxn t : changed) {
                if (!"PENDING".equals(t.getStatus())) {
                    finals.put(t.getId(), t);
                }
            }
            if (finals.isEmpty()) {
                return 0;
            }
            List<MonitoringAlert> open = repository.openStuckFor(finals.keySet(), OPEN_STATUSES);
            for (MonitoringAlert a : open) {
                MonitoringTxn t = finals.get(a.getMonitoringTxnId());
                a.setStatus(AlertStatus.AUTO_RESOLVED);
                a.setResolvedBy("system");
                a.setResolvedAt(LocalDateTime.now());
                a.setResolutionNotes("The transaction got a final status: " + t.getStatus()
                        + (t.getRawStatus() == null ? "" : " (" + t.getRawStatus() + ")"));
            }
            repository.saveAll(open);
            return open.size();
        } catch (Exception e) {
            log.error("[MONITORING] Could not auto-resolve stuck alerts: {}", e.getMessage());
            return 0;
        }
    }

    // ---- the admin's actions ----

    @Transactional(readOnly = true)
    public PageResult<AlertDto> list(String status, String severity, Long ruleId, String accountType, String accountId,
                                     String subProductId, LocalDate from, LocalDate to, int page, int size) {
        Page<MonitoringAlert> rows = repository.search(parseStatus(status), parseSeverity(severity), ruleId,
                blank(accountType), blank(accountId), blank(subProductId),
                from == null ? null : from.atStartOfDay(), to == null ? null : to.plusDays(1).atStartOfDay(),
                PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 200)));
        return new PageResult<>(rows.map(MonitoringAlertService::toDto).getContent(), rows.getTotalElements(),
                rows.getNumber(), rows.getSize());
    }

    @Transactional
    public AlertDto acknowledge(Long id) {
        MonitoringAlert a = require(id);
        if (a.getStatus() != AlertStatus.OPEN) {
            throw new IllegalArgumentException("Only an open alert can be acknowledged (this one is "
                    + a.getStatus().name().toLowerCase(Locale.ROOT).replace('_', ' ') + ")");
        }
        a.setStatus(AlertStatus.ACKNOWLEDGED);
        a.setAcknowledgedBy(actor());
        a.setAcknowledgedAt(LocalDateTime.now());
        return toDto(repository.save(a));
    }

    @Transactional
    public AlertDto resolve(Long id, String notes) {
        return close(id, AlertStatus.RESOLVED, notes);
    }

    @Transactional
    public AlertDto falsePositive(Long id, String notes) {
        return close(id, AlertStatus.FALSE_POSITIVE, notes);
    }

    private AlertDto close(Long id, AlertStatus to, String notes) {
        MonitoringAlert a = require(id);
        if (!OPEN_STATUSES.contains(a.getStatus())) {
            throw new IllegalArgumentException("This alert is already closed");
        }
        String n = notes == null ? "" : notes.trim();
        if (n.length() < 3) {
            throw new IllegalArgumentException("Write a short note on what was checked and decided");
        }
        a.setStatus(to);
        a.setResolvedBy(actor());
        a.setResolvedAt(LocalDateTime.now());
        a.setResolutionNotes(MonitoringIngestService.cut(n, 1000));
        if (a.getAcknowledgedBy() == null) {
            a.setAcknowledgedBy(a.getResolvedBy());
            a.setAcknowledgedAt(a.getResolvedAt());
        }
        return toDto(repository.save(a));
    }

    /** The alerts matching the filters as CSV (at most 10,000 rows). */
    @Transactional(readOnly = true)
    public String exportCsv(String status, String severity, Long ruleId, String accountType, String accountId,
                            String subProductId, LocalDate from, LocalDate to) {
        Page<MonitoringAlert> rows = repository.search(parseStatus(status), parseSeverity(severity), ruleId,
                blank(accountType), blank(accountId), blank(subProductId),
                from == null ? null : from.atStartOfDay(), to == null ? null : to.plusDays(1).atStartOfDay(),
                PageRequest.of(0, 10_000));
        DateTimeFormatter f = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        StringBuilder sb = new StringBuilder("Alert ID,Raised At,Severity,Status,Rule,Account Type,Account ID,"
                + "Account Name,Sub-product,Transaction,Amount,Message,Acknowledged By,Closed By,Closed At,Notes\n");
        for (MonitoringAlert a : rows) {
            sb.append(a.getId()).append(',')
                    .append(a.getCreatedAt() == null ? "" : a.getCreatedAt().format(f)).append(',')
                    .append(a.getSeverity()).append(',').append(a.getStatus()).append(',')
                    .append(csv(a.getRuleName())).append(',').append(csv(a.getAccountType())).append(',')
                    .append(csv(a.getAccountId())).append(',').append(csv(a.getAccountName())).append(',')
                    .append(csv(a.getSubProductTitle())).append(',').append(csv(a.getTransactionRef())).append(',')
                    .append(a.getAmount() == null ? "" : a.getAmount().toPlainString()).append(',')
                    .append(csv(a.getMessage())).append(',').append(csv(a.getAcknowledgedBy())).append(',')
                    .append(csv(a.getResolvedBy())).append(',')
                    .append(a.getResolvedAt() == null ? "" : a.getResolvedAt().format(f)).append(',')
                    .append(csv(a.getResolutionNotes())).append('\n');
        }
        return sb.toString();
    }

    @Transactional(readOnly = true)
    public long countOpen() {
        return repository.countByStatusIn(OPEN_STATUSES);
    }

    @Transactional(readOnly = true)
    public long countOpen(AlertSeverity severity) {
        return repository.countByStatusInAndSeverity(OPEN_STATUSES, severity);
    }

    // ---- helpers ----

    static AlertDto toDto(MonitoringAlert a) {
        return new AlertDto(a.getId(), a.getRuleId(), a.getRuleName(),
                a.getRuleType() == null ? null : a.getRuleType().name(), a.getSeverity().name(), a.getStatus().name(),
                a.getAccountType(), a.getAccountId(), a.getAccountName(), a.getSubProductId(), a.getSubProductTitle(),
                a.getTransactionRef(), a.getAmount(), a.getMessage(), a.getAcknowledgedBy(), a.getAcknowledgedAt(),
                a.getResolvedBy(), a.getResolvedAt(), a.getResolutionNotes(), a.getCreatedAt());
    }

    private String accountName(String type, String id) {
        if (type == null || id == null) {
            return null;
        }
        try {
            return MonitoringIngestService.cut(accounts.name(type, id), 200);
        } catch (Exception e) {
            return null;
        }
    }

    private MonitoringAlert require(Long id) {
        return repository.findById(id).orElseThrow(() -> new IllegalArgumentException("Alert not found"));
    }

    /** Empty = every status; NEEDS_REVIEW = open and acknowledged. */
    private static Collection<AlertStatus> parseStatus(String s) {
        if (s == null || s.isBlank()) {
            return List.of(AlertStatus.values());
        }
        if (s.trim().equalsIgnoreCase("NEEDS_REVIEW")) {
            return OPEN_STATUSES;
        }
        try {
            return List.of(AlertStatus.valueOf(s.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown alert status " + s);
        }
    }

    private static AlertSeverity parseSeverity(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return AlertSeverity.valueOf(s.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown severity " + s);
        }
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String csv(String s) {
        if (s == null) {
            return "";
        }
        String v = s.replace("\r", " ").replace("\n", " ");
        // Stops a spreadsheet from running a value as a formula.
        if (!v.isEmpty() && "=+-@".indexOf(v.charAt(0)) >= 0) {
            v = "'" + v;
        }
        return v.contains(",") || v.contains("\"") ? "\"" + v.replace("\"", "\"\"") + "\"" : v;
    }

    static String actor() {
        String a = RoutingActor.get();
        return a == null || a.isBlank() ? "admin" : a;
    }
}
