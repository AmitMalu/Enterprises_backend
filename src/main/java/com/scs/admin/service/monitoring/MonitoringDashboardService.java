package com.scs.admin.service.monitoring;

import com.scs.admin.dto.monitoring.MonitoringDtos.*;
import com.scs.admin.entities.monitoring.AlertSeverity;
import com.scs.admin.entities.monitoring.MonitoringScanState;
import com.scs.admin.repositories.monitoring.MonitoringAlertRepository;
import com.scs.admin.repositories.monitoring.MonitoringRuleRepository;
import com.scs.admin.repositories.monitoring.MonitoringScanStateRepository;
import com.scs.admin.repositories.monitoring.MonitoringTxnRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

/** The numbers on the Transaction Monitoring dashboard. Reads monitoring's own tables only. */
@Service
@RequiredArgsConstructor
public class MonitoringDashboardService {

    private final MonitoringTxnRepository txnRepository;
    private final MonitoringAlertRepository alertRepository;
    private final MonitoringRuleRepository ruleRepository;
    private final MonitoringScanStateRepository stateRepository;
    private final MonitoringAlertService alerts;
    private final TransactionMonitoringScheduler scheduler;
    private final com.scs.admin.repositories.SubProductsRepository subProductsRepository;

    @Transactional(readOnly = true)
    public Dashboard dashboard() {
        Map<String, Long> bySeverity = new LinkedHashMap<>();
        for (AlertSeverity s : AlertSeverity.values()) {
            bySeverity.put(s.name(), alerts.countOpen(s));
        }

        Map<String, long[]> counts = new LinkedHashMap<>();
        Map<String, BigDecimal> amounts = new HashMap<>();
        Map<String, String> titles = new HashMap<>();
        long total = 0;
        long failed = 0;
        long pending = 0;
        BigDecimal amount = BigDecimal.ZERO;
        Map<String, String> spTitles = new HashMap<>();
        subProductsRepository.findAll().forEach(sp -> spTitles.put(sp.getId(), sp.getSubProductTitle()));
        for (Object[] r : txnRepository.summarySince(LocalDateTime.now().minusHours(24))) {
            String key = r[0] == null ? "?" + r[1] : (String) r[0];
            titles.putIfAbsent(key, r[0] != null && spTitles.get(key) != null ? spTitles.get(key)
                    : r[1] == null ? key : String.valueOf(r[1]));
            long[] c = counts.computeIfAbsent(key, k -> new long[4]);
            long n = (Long) r[3];
            BigDecimal a = r[4] == null ? BigDecimal.ZERO : (BigDecimal) r[4];
            c[0] += n;
            switch (String.valueOf(r[2])) {
                case "SUCCESS" -> c[1] += n;
                case "FAILED" -> c[2] += n;
                default -> c[3] += n;
            }
            amounts.merge(key, a, BigDecimal::add);
            total += n;
            if ("FAILED".equals(r[2])) {
                failed += n;
            } else {
                amount = amount.add(a);
                if ("PENDING".equals(r[2])) {
                    pending += n;
                }
            }
        }
        List<ProductLine> products = new ArrayList<>();
        counts.forEach((k, c) -> products.add(new ProductLine(k.startsWith("?") ? null : k, titles.get(k), c[0], c[1],
                c[2], c[3], amounts.getOrDefault(k, BigDecimal.ZERO))));
        products.sort(Comparator.comparingLong(ProductLine::total).reversed());

        List<AccountLine> top = alertRepository.openByAccount(MonitoringAlertService.OPEN_STATUSES, PageRequest.of(0, 8))
                .stream().map(r -> new AccountLine((String) r[0], (String) r[1], (String) r[2], (Long) r[3])).toList();

        List<AlertDto> recent = alertRepository.search(List.of(com.scs.admin.entities.monitoring.AlertStatus.values()), null, null, null, null, null, null, null,
                PageRequest.of(0, 8)).map(MonitoringAlertService::toDto).getContent();

        List<ScanLine> scanner = stateRepository.findAll().stream()
                .filter(s -> !s.getSourceTable().startsWith("#"))
                .sorted(Comparator.comparing(MonitoringScanState::getSourceTable))
                .map(s -> new ScanLine(s.getSourceTable(), s.getLastId() == null ? 0 : s.getLastId(), s.getLastRunAt(),
                        s.getLastError(), s.getRowsAdded() == null ? 0 : s.getRowsAdded()))
                .toList();

        return new Dashboard(scheduler.isEnabled(), alerts.countOpen(), bySeverity,
                ruleRepository.findByActiveTrue().size(), total, failed, pending, amount, products, top, recent,
                scanner, scheduler.lastSweepAt());
    }
}
