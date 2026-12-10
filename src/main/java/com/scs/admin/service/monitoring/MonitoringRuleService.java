package com.scs.admin.service.monitoring;

import com.scs.admin.dto.monitoring.MonitoringDtos.*;
import com.scs.admin.entities.SubProducts;
import com.scs.admin.entities.monitoring.AlertSeverity;
import com.scs.admin.entities.monitoring.MonitoringRule;
import com.scs.admin.entities.monitoring.MonitoringRuleType;
import com.scs.admin.entities.monitoring.MonitoringScanState;
import com.scs.admin.repositories.SubProductsRepository;
import com.scs.admin.repositories.monitoring.MonitoringRuleRepository;
import com.scs.admin.repositories.monitoring.MonitoringScanStateRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/** Monitoring rules: list, create, edit, switch on/off, delete, and the default set created on first start. */
@Slf4j
@Service
@RequiredArgsConstructor
public class MonitoringRuleService {

    static final List<String> ACCOUNT_TYPES = List.of("RT", "DT", "PT", "SD", "WL");
    private static final String SEEDED_MARKER = "#default-rules-created";

    private static final Map<MonitoringRuleType, RuleTypeInfo> TYPES = new LinkedHashMap<>();

    static {
        TYPES.put(MonitoringRuleType.AMOUNT_THRESHOLD, new RuleTypeInfo("AMOUNT_THRESHOLD", "High-value transaction",
                "Alert on any single transaction of this amount or more.", List.of("minAmount")));
        TYPES.put(MonitoringRuleType.VELOCITY, new RuleTypeInfo("VELOCITY", "Too many transactions",
                "Alert when one account makes more than this many transactions within the window.",
                List.of("windowMinutes", "maxCount")));
        TYPES.put(MonitoringRuleType.FAILURE_RATE, new RuleTypeInfo("FAILURE_RATE", "Repeated failures",
                "Alert when one account has more than this many failed transactions within the window.",
                List.of("windowMinutes", "maxCount")));
        TYPES.put(MonitoringRuleType.STUCK_PENDING, new RuleTypeInfo("STUCK_PENDING", "Stuck pending",
                "Alert when a transaction is still pending after this many minutes. Closes itself when it finishes.",
                List.of("stuckMinutes")));
        TYPES.put(MonitoringRuleType.REPEATED_AMOUNT, new RuleTypeInfo("REPEATED_AMOUNT", "Same amount repeated",
                "Alert when one account makes this many or more transactions of exactly the same amount in a day.",
                List.of("maxCount")));
        TYPES.put(MonitoringRuleType.DAILY_VOLUME, new RuleTypeInfo("DAILY_VOLUME", "Daily volume per account",
                "Alert when one account's transactions today (not failed) add up to more than this amount.",
                List.of("maxAmount")));
    }

    private final MonitoringRuleRepository repository;
    private final MonitoringScanStateRepository stateRepository;
    private final SubProductsRepository subProductsRepository;

    @Transactional(readOnly = true)
    public List<RuleDto> list() {
        return repository.findAllByOrderByIdAsc().stream().map(this::toDto).toList();
    }

    @Transactional(readOnly = true)
    public List<MonitoringRule> activeRules() {
        return repository.findByActiveTrue();
    }

    @Transactional
    public RuleDto create(RuleRequest req) {
        MonitoringRule r = new MonitoringRule();
        r.setCreatedBy(MonitoringAlertService.actor());
        apply(r, req);
        return toDto(repository.save(r));
    }

    @Transactional
    public RuleDto update(Long id, RuleRequest req) {
        MonitoringRule r = require(id);
        apply(r, req);
        return toDto(repository.save(r));
    }

    @Transactional
    public RuleDto setActive(Long id, boolean active) {
        MonitoringRule r = require(id);
        r.setActive(active);
        r.setUpdatedAt(LocalDateTime.now());
        r.setUpdatedBy(MonitoringAlertService.actor());
        return toDto(repository.save(r));
    }

    /** Deleting a rule keeps its alerts (they carry the rule's name). */
    @Transactional
    public void delete(Long id) {
        repository.delete(require(id));
    }

    @Transactional(readOnly = true)
    public Meta meta(boolean enabled) {
        List<Option> sps = subProductsRepository.findAll().stream()
                .sorted(Comparator.comparing(SubProducts::getId))
                .map(sp -> new Option(sp.getId(), sp.getSubProductTitle() + " (" + sp.getId() + ")"))
                .toList();
        List<Option> types = List.of(new Option("RT", "Retailers"), new Option("DT", "Distributors"),
                new Option("PT", "Partners"), new Option("SD", "Super Distributors"), new Option("WL", "White Labels"));
        return new Meta(new ArrayList<>(TYPES.values()),
                Arrays.stream(AlertSeverity.values()).map(Enum::name).toList(), sps, types, enabled);
    }

    /** Creates the default rules once, the first time monitoring starts. They can then be edited or switched off. */
    @Transactional
    public void createDefaultsOnce() {
        if (stateRepository.existsById(SEEDED_MARKER)) {
            return;
        }
        if (repository.count() == 0) {
            add("High-value transaction", "Any single transaction of ₹50,000 or more.",
                    MonitoringRuleType.AMOUNT_THRESHOLD, AlertSeverity.HIGH, r -> r.setMinAmount(new BigDecimal("50000")));
            add("Too many transactions", "More than 20 transactions by one account in 10 minutes.",
                    MonitoringRuleType.VELOCITY, AlertSeverity.MEDIUM, r -> {
                        r.setWindowMinutes(10);
                        r.setMaxCount(20);
                    });
            add("Repeated failures", "More than 5 failed transactions by one account in 30 minutes.",
                    MonitoringRuleType.FAILURE_RATE, AlertSeverity.HIGH, r -> {
                        r.setWindowMinutes(30);
                        r.setMaxCount(5);
                    });
            add("Stuck pending", "A transaction still pending after 30 minutes.",
                    MonitoringRuleType.STUCK_PENDING, AlertSeverity.MEDIUM, r -> r.setStuckMinutes(30));
            add("Same amount repeated", "10 or more transactions of exactly the same amount by one account in a day.",
                    MonitoringRuleType.REPEATED_AMOUNT, AlertSeverity.LOW, r -> r.setMaxCount(10));
            add("Daily volume per account", "One account's transactions today total more than ₹5,00,000.",
                    MonitoringRuleType.DAILY_VOLUME, AlertSeverity.HIGH, r -> r.setMaxAmount(new BigDecimal("500000")));
            log.info("[MONITORING] Created the 6 default monitoring rules");
        }
        MonitoringScanState marker = new MonitoringScanState();
        marker.setSourceTable(SEEDED_MARKER);
        marker.setLastRunAt(LocalDateTime.now());
        stateRepository.save(marker);
    }

    private void add(String name, String description, MonitoringRuleType type, AlertSeverity severity,
                     java.util.function.Consumer<MonitoringRule> numbers) {
        MonitoringRule r = new MonitoringRule();
        r.setName(name);
        r.setDescription(description);
        r.setRuleType(type);
        r.setSeverity(severity);
        r.setActive(true);
        r.setCreatedBy("system");
        r.setUpdatedBy("system");
        numbers.accept(r);
        repository.save(r);
    }

    // ---- validation ----

    private void apply(MonitoringRule r, RuleRequest req) {
        if (req == null) {
            throw new IllegalArgumentException("Nothing to save");
        }
        String name = req.name() == null ? "" : req.name().trim().replaceAll("\\s+", " ");
        if (name.length() < 3 || name.length() > 150) {
            throw new IllegalArgumentException("Rule name must be 3 to 150 characters");
        }
        MonitoringRuleType type;
        try {
            type = MonitoringRuleType.valueOf(req.ruleType() == null ? "" : req.ruleType().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Choose the rule type");
        }
        AlertSeverity severity;
        try {
            severity = AlertSeverity.valueOf(req.severity() == null ? "" : req.severity().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Choose the severity");
        }
        Set<String> knownSps = subProductsRepository.findAll().stream().map(SubProducts::getId).collect(Collectors.toSet());
        List<String> sps = clean(req.subProducts());
        for (String sp : sps) {
            if (!knownSps.contains(sp)) {
                throw new IllegalArgumentException("Unknown sub-product " + sp);
            }
        }
        List<String> types = clean(req.accountTypes()).stream().map(s -> s.toUpperCase(Locale.ROOT)).toList();
        for (String t : types) {
            if (!ACCOUNT_TYPES.contains(t)) {
                throw new IllegalArgumentException("Account type must be one of " + String.join(", ", ACCOUNT_TYPES));
            }
        }

        BigDecimal minAmount = null;
        BigDecimal maxAmount = null;
        Integer window = null;
        Integer count = null;
        Integer stuck = null;
        switch (type) {
            case AMOUNT_THRESHOLD -> minAmount = positive(req.minAmount(), "Amount");
            case VELOCITY, FAILURE_RATE -> {
                window = between(req.windowMinutes(), 1, 1440, "Window (minutes)");
                count = between(req.maxCount(), 1, 100_000, type == MonitoringRuleType.VELOCITY
                        ? "Maximum transactions" : "Maximum failures");
            }
            case STUCK_PENDING -> stuck = between(req.stuckMinutes(), 5, 2880, "Pending for (minutes)");
            case REPEATED_AMOUNT -> count = between(req.maxCount(), 2, 100_000, "Number of times");
            case DAILY_VOLUME -> maxAmount = positive(req.maxAmount(), "Daily amount");
        }

        r.setName(name);
        r.setDescription(req.description() == null || req.description().isBlank() ? null
                : MonitoringIngestService.cut(req.description().trim(), 500));
        r.setRuleType(type);
        r.setSeverity(severity);
        r.setActive(req.active() == null || req.active());
        r.setSubProducts(sps.isEmpty() ? null : String.join(",", sps));
        r.setAccountTypes(types.isEmpty() ? null : String.join(",", types));
        r.setMinAmount(minAmount);
        r.setMaxAmount(maxAmount);
        r.setWindowMinutes(window);
        r.setMaxCount(count);
        r.setStuckMinutes(stuck);
        r.setUpdatedAt(LocalDateTime.now());
        r.setUpdatedBy(MonitoringAlertService.actor());
    }

    private static BigDecimal positive(BigDecimal v, String label) {
        if (v == null || v.signum() <= 0) {
            throw new IllegalArgumentException(label + " must be more than zero");
        }
        return v;
    }

    private static Integer between(Integer v, int min, int max, String label) {
        if (v == null || v < min || v > max) {
            throw new IllegalArgumentException(label + " must be between " + min + " and " + max);
        }
        return v;
    }

    private static List<String> clean(List<String> in) {
        if (in == null) {
            return List.of();
        }
        return in.stream().filter(Objects::nonNull).map(String::trim).filter(s -> !s.isEmpty()).distinct().toList();
    }

    static Set<String> csvSet(String csv) {
        if (csv == null || csv.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(csv.split(",")).map(String::trim).filter(s -> !s.isEmpty())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private MonitoringRule require(Long id) {
        return repository.findById(id).orElseThrow(() -> new IllegalArgumentException("Rule not found"));
    }

    private RuleDto toDto(MonitoringRule r) {
        return new RuleDto(r.getId(), r.getName(), r.getDescription(), r.getRuleType().name(), r.getSeverity().name(),
                Boolean.TRUE.equals(r.getActive()), new ArrayList<>(csvSet(r.getSubProducts())),
                new ArrayList<>(csvSet(r.getAccountTypes())), r.getMinAmount(), r.getMaxAmount(), r.getWindowMinutes(),
                r.getMaxCount(), r.getStuckMinutes(), summary(r), r.getUpdatedAt(), r.getUpdatedBy());
    }

    static String summary(MonitoringRule r) {
        return switch (r.getRuleType()) {
            case AMOUNT_THRESHOLD -> "One transaction ≥ " + MonitoringRuleEngine.rupees(r.getMinAmount());
            case VELOCITY -> "> " + r.getMaxCount() + " transactions in " + r.getWindowMinutes() + " min";
            case FAILURE_RATE -> "> " + r.getMaxCount() + " failures in " + r.getWindowMinutes() + " min";
            case STUCK_PENDING -> "Pending > " + r.getStuckMinutes() + " min";
            case REPEATED_AMOUNT -> "Same amount ≥ " + r.getMaxCount() + " times a day";
            case DAILY_VOLUME -> "Today's total > " + MonitoringRuleEngine.rupees(r.getMaxAmount());
        };
    }
}
