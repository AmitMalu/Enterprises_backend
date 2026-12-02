package com.scs.admin.service.routing;

import com.scs.admin.entities.routing.RoutingAssignment;
import com.scs.admin.entities.routing.RoutingProfile;
import com.scs.admin.entities.routing.RoutingProfileVendor;
import com.scs.admin.entities.vendor.Vendors;
import com.scs.admin.repositories.routing.RoutingAssignmentRepository;
import com.scs.admin.repositories.routing.RoutingAttemptRepository;
import com.scs.admin.repositories.routing.RoutingProfileRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The one place that decides which vendor a new transaction uses.
 *
 * <p>It answers "use the default" (the old Vendor Routing master, exactly as before) whenever routing does not
 * apply: the Routing Engine is off or the account is not in the pilot, the account has no routing for the
 * sub-product, the routing is switched off, or anything goes wrong while reading routing. Only when routing applies
 * does it return the routing's vendors, in order, without those that cannot take this transaction (switched off,
 * inactive, unlinked, outside min/max, or over a daily / monthly / yearly limit). If none is left, the transaction
 * is refused before any money moves.</p>
 *
 * <p>Only the start of a new transaction may ask this. Status checks, callbacks and refunds keep using the vendor
 * that took the transaction.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RoutingVendorChooser {

    private static final Set<String> ROUTABLE_TYPES = Set.copyOf(RoutingAccountDirectory.TYPES);

    private final RoutingSwitchService switches;
    private final RoutingAssignmentRepository assignmentRepository;
    private final RoutingProfileRepository profileRepository;
    private final RoutingAttemptRepository attemptRepository;
    private final RoutingConfigService configService;
    private final com.scs.admin.util.TokenUtil tokenUtil;
    private final org.springframework.context.ApplicationContext applicationContext;

    /**
     * @param useDefault true = run the old code path unchanged.
     * @param vendors    the vendors to use, in order (empty when useDefault or refused).
     * @param refusal    set when routing applies but no vendor can take this transaction: show it and stop.
     */
    public record Choice(boolean useDefault, List<Vendors> vendors, Long profileId, String profileName,
                         String refusal) {

        static Choice useDefaultRouting() {
            return new Choice(true, List.of(), null, null, null);
        }

        public boolean refused() {
            return !useDefault && refusal != null;
        }

        /** The first vendor to try (routing only). */
        public Vendors vendor() {
            return vendors.isEmpty() ? null : vendors.get(0);
        }

        /** The same choice with another vendor first (after the first one could not be used). */
        public Choice withVendor(Vendors v) {
            return new Choice(false, List.of(v), profileId, profileName, null);
        }
    }

    /** RT, DT, PT, SD or WL from a hierarchy id like SCS-RT-001; null when it is not one of those. */
    public static String accountTypeOf(String accountId) {
        if (accountId == null) {
            return null;
        }
        String[] parts = accountId.trim().split("-");
        if (parts.length < 2) {
            return null;
        }
        String t = parts[1].toUpperCase(Locale.ROOT);
        return ROUTABLE_TYPES.contains(t) ? t : null;
    }

    /** Runs in its own read-only transaction so a routing problem can never roll back the caller's transaction. */
    @Transactional(readOnly = true, propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public Choice choose(String subProductId, String accountId, BigDecimal amount) {
        try {
            String type = accountTypeOf(accountId);
            if (type == null || subProductId == null) {
                return Choice.useDefaultRouting();
            }
            String id = accountId.trim();
            if (!switches.engineAppliesTo(type, id)) {
                return Choice.useDefaultRouting();
            }
            RoutingAssignment assignment = assignmentRepository.findForAccount(subProductId, type, id).orElse(null);
            if (assignment == null) {
                return Choice.useDefaultRouting();
            }
            RoutingProfile profile = profileRepository.findByIdWithVendors(assignment.getProfile().getId()).orElse(null);
            if (profile == null || !Boolean.TRUE.equals(profile.getStatus())) {
                return Choice.useDefaultRouting();
            }

            List<Vendors> usable = new ArrayList<>();
            String firstReason = null;
            for (RoutingProfileVendor pv : profile.getVendors()) {
                String reason = configService.ineligibleReason(subProductId, pv, amount);
                if (reason == null) {
                    reason = limitReason(profile.getId(), pv, amount);
                }
                if (reason == null) {
                    usable.add(pv.getVendor());
                } else {
                    log.info("[ROUTING] {} skipped for {} ({}): {}", pv.getVendor().getVendorName(), id,
                            profile.getName(), reason);
                    if (firstReason == null) {
                        firstReason = publicReason(reason, pv);
                    }
                }
            }
            if (usable.isEmpty()) {
                String msg = firstReason != null ? firstReason
                        : "This service is not available right now. Please try again later.";
                log.warn("[ROUTING] No vendor can take subProduct={} account={} amount={} on \"{}\"",
                        subProductId, id, amount, profile.getName());
                return new Choice(false, List.of(), profile.getId(), profile.getName(), msg);
            }
            log.info("[ROUTING] subProduct={} account={} amount={} -> \"{}\" vendor {}", subProductId, id, amount,
                    profile.getName(), usable.get(0).getVendorName());
            return new Choice(false, List.copyOf(usable), profile.getId(), profile.getName(), null);
        } catch (Exception e) {
            // Never block a transaction because of routing: fall back to the default Vendor Routing.
            log.error("[ROUTING] Error while choosing a vendor (subProduct={}, account={}); using the default "
                    + "Vendor Routing: {}", subProductId, accountId, e.getMessage(), e);
            return Choice.useDefaultRouting();
        }
    }

    /**
     * The vendor name the retailer portal should show for a sub-product at login (it opens that vendor's screen,
     * for example the A2Z or the Bill Avenue bill-payment form). When routing applies to the account: Vendor 1 of its
     * routing that is switched on, active and linked (amounts and limits are checked at payment time). Otherwise, or
     * on any doubt, the default name unchanged.
     */
    @Transactional(readOnly = true, propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public String screenVendorName(String subProductId, String accountId, String defaultName) {
        try {
            String type = accountTypeOf(accountId);
            if (type == null || subProductId == null || !switches.engineAppliesTo(type, accountId.trim())) {
                return defaultName;
            }
            RoutingAssignment assignment = assignmentRepository
                    .findForAccount(subProductId, type, accountId.trim()).orElse(null);
            if (assignment == null) {
                return defaultName;
            }
            RoutingProfile profile = profileRepository.findByIdWithVendors(assignment.getProfile().getId()).orElse(null);
            if (profile == null || !Boolean.TRUE.equals(profile.getStatus())) {
                return defaultName;
            }
            for (RoutingProfileVendor pv : profile.getVendors()) {
                if (configService.ineligibleReason(subProductId, pv, null) == null) {
                    return pv.getVendor().getVendorName();
                }
            }
            return defaultName;
        } catch (Exception e) {
            log.error("[ROUTING] Could not work out the screen vendor (subProduct={}, account={}): {}",
                    subProductId, accountId, e.getMessage());
            return defaultName;
        }
    }

    /**
     * Menu Rules: should the retailer portal hide this sub-product for this account? Only when Menu Rules apply to
     * the account and it has no routing switched on for the sub-product. Sub-products without a vendor (wallet
     * functions such as fund request or transfers) and Verification (used inside other flows) are never hidden.
     * Any doubt or error answers false, so the menu stays as it is.
     */
    @Transactional(readOnly = true, propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public boolean hiddenByMenuRules(String subProductId, String accountId, String defaultVendorName,
                                     String productName) {
        try {
            if (defaultVendorName == null || defaultVendorName.isBlank() || "N/A".equalsIgnoreCase(defaultVendorName)
                    || (productName != null && productName.trim().equalsIgnoreCase("VERIFICATION"))) {
                return false;
            }
            String type = accountTypeOf(accountId);
            if (type == null || subProductId == null || !switches.menuRulesApplyTo(type, accountId.trim())) {
                return false;
            }
            RoutingAssignment assignment = assignmentRepository
                    .findForAccount(subProductId, type, accountId.trim()).orElse(null);
            return assignment == null || !Boolean.TRUE.equals(assignment.getProfile().getStatus());
        } catch (Exception e) {
            log.error("[ROUTING] Menu rule check failed (subProduct={}, account={}); menu kept: {}",
                    subProductId, accountId, e.getMessage());
            return false;
        }
    }

    /** A product whose every sub-product was hidden by Menu Rules is hidden too. */
    public static boolean allHiddenByMenuRules(List<java.util.Map<String, Object>> subProducts) {
        return subProducts != null && !subProducts.isEmpty()
                && subProducts.stream().allMatch(sp -> Boolean.TRUE.equals(sp.get("hiddenByRouting")));
    }

    /**
     * Same as {@link #screenVendorName} for the logged-in account of the current request (read from its token).
     * Any problem reading the account answers the default name unchanged.
     */
    public String screenVendorNameForCurrentUser(String subProductId, String defaultName) {
        String accountId;
        try {
            accountId = tokenUtil.extractHierarchyId();
        } catch (Exception e) {
            return defaultName;
        }
        return self().screenVendorName(subProductId, accountId, defaultName);
    }

    /** This bean through its proxy, so that the transaction settings of screenVendorName apply. */
    private RoutingVendorChooser self() {
        return applicationContext.getBean(RoutingVendorChooser.class);
    }

    /** Why the vendor is over a daily, monthly or yearly limit for this amount, or null when it is within them. */
    private String limitReason(Long profileId, RoutingProfileVendor pv, BigDecimal amount) {
        if (pv.getDailyTransactionLimit() == null && pv.getDailyAmountLimit() == null
                && pv.getMonthlyTransactionLimit() == null && pv.getMonthlyAmountLimit() == null
                && pv.getYearlyTransactionLimit() == null && pv.getYearlyAmountLimit() == null) {
            return null;
        }
        LocalDate today = LocalDate.now();
        String r = periodReason("daily", profileId, pv, today.atStartOfDay(),
                pv.getDailyTransactionLimit(), pv.getDailyAmountLimit(), amount);
        if (r == null) {
            r = periodReason("monthly", profileId, pv, today.withDayOfMonth(1).atStartOfDay(),
                    pv.getMonthlyTransactionLimit(), pv.getMonthlyAmountLimit(), amount);
        }
        if (r == null) {
            r = periodReason("yearly", profileId, pv, today.withDayOfYear(1).atStartOfDay(),
                    pv.getYearlyTransactionLimit(), pv.getYearlyAmountLimit(), amount);
        }
        return r;
    }

    private String periodReason(String period, Long profileId, RoutingProfileVendor pv, LocalDateTime since,
                                Integer countLimit, BigDecimal amountLimit, BigDecimal amount) {
        if (countLimit == null && amountLimit == null) {
            return null;
        }
        List<Object[]> rows = attemptRepository.usageSince(profileId, pv.getVendor().getId(), since);
        Object[] row = rows.isEmpty() ? new Object[]{0L, BigDecimal.ZERO} : rows.get(0);
        long count = row[0] == null ? 0 : ((Number) row[0]).longValue();
        BigDecimal taken = row[1] == null ? BigDecimal.ZERO : new BigDecimal(row[1].toString());
        if (countLimit != null && count + 1 > countLimit) {
            return "LIMIT:" + period + " transaction limit reached (" + count + " of " + countLimit + ")";
        }
        if (amountLimit != null) {
            BigDecimal after = taken.add(amount == null ? BigDecimal.ZERO : amount);
            if (after.compareTo(amountLimit) > 0) {
                return "LIMIT:" + period + " amount limit reached (" + RoutingConfigService.plain(taken) + " of "
                        + RoutingConfigService.plain(amountLimit) + ")";
            }
        }
        return null;
    }

    /** Words that are safe to show to a retailer: the allowed amounts or the limit period, never vendor names. */
    private static String publicReason(String reason, RoutingProfileVendor pv) {
        if (reason.startsWith("Amount is below") && pv.getMinAmount() != null) {
            return "Amount is below the minimum allowed (₹" + RoutingConfigService.plain(pv.getMinAmount()) + ").";
        }
        if (reason.startsWith("Amount is above") && pv.getMaxAmount() != null) {
            return "Amount is above the maximum allowed (₹" + RoutingConfigService.plain(pv.getMaxAmount()) + ").";
        }
        if (reason.startsWith("LIMIT:daily")) {
            return "Today's limit for this service has been reached. Please try again tomorrow.";
        }
        if (reason.startsWith("LIMIT:monthly")) {
            return "This month's limit for this service has been reached.";
        }
        if (reason.startsWith("LIMIT:yearly")) {
            return "This year's limit for this service has been reached.";
        }
        return null;
    }
}
