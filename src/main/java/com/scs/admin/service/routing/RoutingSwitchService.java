package com.scs.admin.service.routing;

import com.scs.admin.dto.routing.RoutingDtos.*;
import com.scs.admin.entities.routing.RoutingAttempt;
import com.scs.admin.entities.routing.RoutingSetting;
import com.scs.admin.repositories.routing.RoutingAttemptRepository;
import com.scs.admin.repositories.routing.RoutingSettingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * The two admin switches of Payment Vendor Routing, stored in routing_settings:
 * <ul>
 *   <li>Routing Engine: OFF = every transaction uses the old (default) Vendor Routing; PILOT = only the listed
 *       accounts use their routing; ON = every account with a routing uses it.</li>
 *   <li>Menu Rules: OFF = menus as today; PILOT / ON = the retailer portal shows a product only when the account
 *       has a routing for it.</li>
 * </ul>
 * Both start OFF. Values are cached for 15 seconds so a change takes effect without a restart. Any error reading
 * them answers OFF, which keeps the current behaviour.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RoutingSwitchService {

    public enum Mode { OFF, PILOT, ON }

    static final String KEY_ENGINE_MODE = "engine.mode";
    static final String KEY_ENGINE_PILOT = "engine.pilot-accounts";
    static final String KEY_MENU_MODE = "menu.mode";
    static final String KEY_MENU_ACCOUNTS = "menu.accounts";
    private static final long CACHE_MILLIS = 15_000;

    private final RoutingSettingRepository settingRepository;
    private final RoutingAttemptRepository attemptRepository;
    private final RoutingAccountDirectory accounts;
    private final RoutingConfigService configService;

    private record Snapshot(Mode engine, Set<String> pilot, Mode menu, Set<String> menuAccounts, long loadedAt) {
    }

    private volatile Snapshot cache;

    // ---- read (cached; used by transactions from Step 2 onward) ----

    /** Should this account's transactions follow its routing? false on any doubt. */
    public boolean engineAppliesTo(String accountType, String accountId) {
        Snapshot s = snapshot();
        return switch (s.engine()) {
            case OFF -> false;
            case ON -> true;
            case PILOT -> s.pilot().contains(key(accountType, accountId));
        };
    }

    /** Do menu rules apply to this account? false on any doubt (menus stay as they are). */
    public boolean menuRulesApplyTo(String accountType, String accountId) {
        Snapshot s = snapshot();
        return switch (s.menu()) {
            case OFF -> false;
            case ON -> true;
            case PILOT -> s.menuAccounts().contains(key(accountType, accountId));
        };
    }

    private Snapshot snapshot() {
        Snapshot s = cache;
        long now = System.currentTimeMillis();
        if (s != null && now - s.loadedAt() < CACHE_MILLIS) {
            return s;
        }
        try {
            Mode engine = settingRepository.findById(KEY_ENGINE_MODE).map(x -> parseMode(x.getValue())).orElse(Mode.OFF);
            Set<String> pilot = settingRepository.findById(KEY_ENGINE_PILOT).map(x -> parseKeys(x.getValue())).orElse(Set.of());
            Mode menu = settingRepository.findById(KEY_MENU_MODE).map(x -> parseMode(x.getValue())).orElse(Mode.OFF);
            Set<String> menuAcc = settingRepository.findById(KEY_MENU_ACCOUNTS).map(x -> parseKeys(x.getValue())).orElse(Set.of());
            s = new Snapshot(engine, pilot, menu, menuAcc, now);
        } catch (Exception e) {
            log.error("[ROUTING] Could not read routing switches, treating them as OFF: {}", e.getMessage());
            s = new Snapshot(Mode.OFF, Set.of(), Mode.OFF, Set.of(), now);
        }
        cache = s;
        return s;
    }

    // ---- admin page ----

    @Transactional(readOnly = true)
    public EngineStatus engineStatus() {
        RoutingSetting mode = settingRepository.findById(KEY_ENGINE_MODE).orElse(null);
        Set<String> keys = settingRepository.findById(KEY_ENGINE_PILOT).map(x -> parseKeys(x.getValue())).orElse(Set.of());
        return new EngineStatus(mode == null ? Mode.OFF.name() : parseMode(mode.getValue()).name(), describe(keys),
                mode == null ? null : mode.getUpdatedBy(), mode == null ? null : mode.getUpdatedAt());
    }

    @Transactional
    public EngineStatus saveEngine(EngineRequest req) {
        Mode mode = requireMode(req == null ? null : req.mode());
        Set<String> keys = cleanKeys(req == null ? null : req.pilotAccounts());
        if (mode == Mode.PILOT && keys.isEmpty()) {
            throw new IllegalArgumentException("Choose at least one pilot account, or pick Off or On");
        }
        String before = engineStatus().mode();
        store(KEY_ENGINE_MODE, mode.name());
        store(KEY_ENGINE_PILOT, String.join(",", keys));
        configService.audit(null, null, "ENGINE_CHANGED", "Routing Engine: " + before + " → " + mode
                + (mode == Mode.PILOT ? " (" + keys.size() + " pilot account(s): " + abbreviate(keys) + ")" : ""));
        cache = null;
        return engineStatus();
    }

    @Transactional(readOnly = true)
    public PageResult<AttemptRow> attempts(int page, int size) {
        Page<RoutingAttempt> rows = attemptRepository.latest(PageRequest.of(Math.max(0, page),
                Math.min(Math.max(1, size), 100)));
        return new PageResult<>(rows.map(a -> new AttemptRow(a.getId(), a.getCreatedAt(), a.getTransactionRef(),
                a.getSubProductId(), a.getAccountType(), a.getAccountId(), a.getAmount(), a.getAttemptNo(),
                a.getVendorName(), a.getStatus(), Boolean.TRUE.equals(a.getUsedDefault()), a.getMessage()))
                .getContent(), rows.getTotalElements(), rows.getNumber(), rows.getSize());
    }

    @Transactional(readOnly = true)
    public MenuRulesStatus menuStatus() {
        RoutingSetting mode = settingRepository.findById(KEY_MENU_MODE).orElse(null);
        Set<String> keys = settingRepository.findById(KEY_MENU_ACCOUNTS).map(x -> parseKeys(x.getValue())).orElse(Set.of());
        return new MenuRulesStatus(mode == null ? Mode.OFF.name() : parseMode(mode.getValue()).name(), describe(keys),
                mode == null ? null : mode.getUpdatedBy(), mode == null ? null : mode.getUpdatedAt());
    }

    @Transactional
    public MenuRulesStatus saveMenu(MenuRulesRequest req) {
        Mode mode = requireMode(req == null ? null : req.mode());
        Set<String> keys = cleanKeys(req == null ? null : req.accounts());
        if (mode == Mode.PILOT && keys.isEmpty()) {
            throw new IllegalArgumentException("Choose at least one account, or pick Off or Everyone");
        }
        String before = menuStatus().mode();
        store(KEY_MENU_MODE, mode.name());
        store(KEY_MENU_ACCOUNTS, String.join(",", keys));
        configService.audit(null, null, "MENU_RULES_CHANGED", "Menu Rules: " + before + " → " + mode
                + (mode == Mode.PILOT ? " (" + keys.size() + " account(s): " + abbreviate(keys) + ")" : ""));
        cache = null;
        return menuStatus();
    }

    // ---- helpers ----

    private void store(String key, String value) {
        RoutingSetting s = settingRepository.findById(key).orElse(new RoutingSetting(key, value, null));
        s.setValue(value);
        s.setUpdatedBy(RoutingConfigService.actor());
        s.setUpdatedAt(LocalDateTime.now());
        settingRepository.save(s);
    }

    private List<AssignmentDto> describe(Set<String> keys) {
        Map<String, List<String>> byType = new LinkedHashMap<>();
        for (String k : keys) {
            int i = k.indexOf(':');
            if (i > 0) {
                byType.computeIfAbsent(k.substring(0, i), x -> new ArrayList<>()).add(k.substring(i + 1));
            }
        }
        List<AssignmentDto> out = new ArrayList<>();
        byType.forEach((type, ids) -> {
            Map<String, String> names;
            try {
                names = accounts.names(type, ids);
            } catch (Exception e) {
                names = Map.of();
            }
            for (String id : ids) {
                out.add(new AssignmentDto(type, id, names.getOrDefault(id, "(not found)"), null));
            }
        });
        return out;
    }

    private Set<String> cleanKeys(List<AccountRef> refs) {
        if (refs == null) {
            return Set.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (AccountRef r : refs) {
            if (r == null || r.id() == null || r.id().isBlank()) {
                continue;
            }
            String t = RoutingAccountDirectory.normalizeType(r.type());
            String id = r.id().trim();
            if (accounts.name(t, id) == null) {
                throw new IllegalArgumentException("No " + t + " account with id " + id);
            }
            out.add(key(t, id));
        }
        return out;
    }

    private static String abbreviate(Set<String> keys) {
        List<String> list = new ArrayList<>(keys);
        String head = list.stream().limit(10).collect(Collectors.joining(", "));
        return list.size() > 10 ? head + " and " + (list.size() - 10) + " more" : head;
    }

    static String key(String type, String id) {
        return (type == null ? "" : type.trim().toUpperCase(Locale.ROOT)) + ":" + (id == null ? "" : id.trim());
    }

    static Mode parseMode(String v) {
        try {
            return v == null ? Mode.OFF : Mode.valueOf(v.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return Mode.OFF;
        }
    }

    private static Mode requireMode(String v) {
        if (v == null || v.isBlank()) {
            throw new IllegalArgumentException("Choose a mode: OFF, PILOT or ON");
        }
        try {
            return Mode.valueOf(v.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Mode must be OFF, PILOT or ON");
        }
    }

    static Set<String> parseKeys(String v) {
        if (v == null || v.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(v.split(","))
                .map(String::trim)
                .filter(s -> s.contains(":"))
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
