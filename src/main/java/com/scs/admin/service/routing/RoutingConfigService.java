package com.scs.admin.service.routing;

import com.scs.admin.dto.routing.RoutingDtos.*;
import com.scs.admin.entities.SubProducts;
import com.scs.admin.entities.VendorRouting;
import com.scs.admin.entities.routing.*;
import com.scs.admin.entities.vendor.Vendors;
import com.scs.admin.repositories.SubProductsRepository;
import com.scs.admin.repositories.VendorRepository;
import com.scs.admin.repositories.VendorRoutingRepository;
import com.scs.admin.repositories.routing.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Payment Vendor Routing configuration: product-vendor links, routings, assignments, the "check an account"
 * simulator and the history. Admin only. Nothing here is used by transactions yet (Step 1): saving a routing
 * does not change how any transaction picks its vendor.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RoutingConfigService {

    static final int MAX_VENDORS = 10;
    static final int MAX_RETRY_COUNT = 5;
    static final int MAX_RETRY_WAIT_SECONDS = 30;

    private final RoutingProductVendorRepository linkRepository;
    private final RoutingProfileRepository profileRepository;
    private final RoutingAssignmentRepository assignmentRepository;
    private final RoutingAuditRepository auditRepository;
    private final SubProductsRepository subProductsRepository;
    private final VendorRepository vendorRepository;
    private final VendorRoutingRepository vendorRoutingRepository;
    private final RoutingAccountDirectory accounts;

    // =====================================================================
    // Dropdowns
    // =====================================================================

    @Transactional(readOnly = true)
    public List<SubProductOption> subProducts() {
        return subProductsRepository.findAll().stream()
                .sorted(Comparator.comparing(SubProducts::getId))
                .map(sp -> new SubProductOption(sp.getId(), sp.getSubProductTitle(), sp.getSubProductCode(),
                        sp.getProduct() == null ? null : sp.getProduct().getId(),
                        sp.getProduct() == null ? "" : sp.getProduct().getName(),
                        Boolean.TRUE.equals(sp.getIsActive())))
                .toList();
    }

    /** Vendors of the sub-product's product (a vendor belongs to one product), with "already linked" marked. */
    @Transactional(readOnly = true)
    public List<VendorOption> vendorsFor(String subProductId) {
        SubProducts sp = requireSubProduct(subProductId);
        Set<String> linked = linkRepository.findAllWithDetails(sp.getId()).stream()
                .map(l -> l.getVendor().getId()).collect(Collectors.toSet());
        Short productId = sp.getProduct() == null ? null : sp.getProduct().getId();
        return vendorRepository.findAll().stream()
                .filter(v -> v.getProduct() != null && Objects.equals(v.getProduct().getId(), productId))
                .sorted(Comparator.comparing(Vendors::getVendorName, String.CASE_INSENSITIVE_ORDER))
                .map(v -> new VendorOption(v.getId(), v.getVendorName(), v.getVendorCode(),
                        Boolean.TRUE.equals(v.getActive()), linked.contains(v.getId())))
                .toList();
    }

    // =====================================================================
    // Product vendors
    // =====================================================================

    @Transactional(readOnly = true)
    public List<ProductVendorDto> listProductVendors(String subProductId) {
        String filter = blankToNull(subProductId);
        return linkRepository.findAllWithDetails(filter).stream().map(this::toDto).toList();
    }

    @Transactional
    public ProductVendorDto saveProductVendor(ProductVendorRequest req) {
        if (req == null || isBlank(req.subProductId()) || isBlank(req.vendorId())) {
            throw new IllegalArgumentException("Sub-product and vendor are required");
        }
        SubProducts sp = requireSubProduct(req.subProductId());
        Vendors vendor = requireVendor(req.vendorId());
        if (vendor.getProduct() == null || sp.getProduct() == null
                || !Objects.equals(vendor.getProduct().getId(), sp.getProduct().getId())) {
            throw new IllegalArgumentException(vendor.getVendorName() + " belongs to another product and cannot serve "
                    + sp.getSubProductTitle());
        }
        boolean enabled = req.enabled() == null || req.enabled();
        RoutingProductVendor link = linkRepository.findLink(sp.getId(), vendor.getId()).orElse(null);
        boolean isNew = link == null;
        if (!enabled && !isNew && profileRepository.countVendorUse(sp.getId(), vendor.getId()) > 0) {
            throw new IllegalArgumentException(vendor.getVendorName() + " is used by a routing of "
                    + sp.getSubProductTitle() + ". Remove it from those routings first.");
        }
        if (isNew) {
            link = new RoutingProductVendor();
            link.setSubProduct(sp);
            link.setVendor(vendor);
            link.setCreatedBy(actor());
        }
        link.setEnabled(enabled);
        link = linkRepository.save(link);
        audit(null, sp.getId(), isNew ? "LINK_ADDED" : "LINK_UPDATED",
                vendor.getVendorName() + " → " + sp.getSubProductTitle() + (enabled ? " (on)" : " (off)"));
        return toDto(link);
    }

    @Transactional
    public void removeProductVendor(Long id) {
        RoutingProductVendor link = linkRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Link not found"));
        String spId = link.getSubProduct().getId();
        if (profileRepository.countVendorUse(spId, link.getVendor().getId()) > 0) {
            throw new IllegalArgumentException(link.getVendor().getVendorName() + " is used by a routing of "
                    + link.getSubProduct().getSubProductTitle() + ". Remove it from those routings first.");
        }
        audit(null, spId, "LINK_REMOVED",
                link.getVendor().getVendorName() + " → " + link.getSubProduct().getSubProductTitle());
        linkRepository.delete(link);
    }

    // =====================================================================
    // Routings
    // =====================================================================

    @Transactional(readOnly = true)
    public List<RoutingDto> listProfiles(String subProductId) {
        Map<Long, Long> counts = assignmentCounts();
        return profileRepository.findAllWithVendors(blankToNull(subProductId)).stream()
                .map(p -> toDto(p, counts.getOrDefault(p.getId(), 0L)))
                .toList();
    }

    @Transactional(readOnly = true)
    public RoutingDto getProfile(Long id) {
        RoutingProfile p = requireProfile(id);
        return toDto(p, assignmentRepository.countByProfile(id));
    }

    @Transactional
    public RoutingDto createProfile(RoutingRequest req) {
        if (req == null || isBlank(req.subProductId())) {
            throw new IllegalArgumentException("Sub-product is required");
        }
        SubProducts sp = requireSubProduct(req.subProductId());
        String name = cleanName(req.name());
        if (profileRepository.nameTaken(sp.getId(), name, null)) {
            throw new IllegalArgumentException("A routing named \"" + name + "\" already exists for "
                    + sp.getSubProductTitle());
        }
        RoutingProfile p = new RoutingProfile();
        p.setSubProduct(sp);
        p.setName(name);
        p.setStatus(req.status() == null || req.status());
        p.setCreatedBy(actor());
        p.setUpdatedBy(actor());
        applyVendors(p, sp, req);
        p = profileRepository.save(p);
        audit(p.getId(), sp.getId(), "ROUTING_CREATED", describe(p));
        return toDto(p, 0);
    }

    @Transactional
    public RoutingDto updateProfile(Long id, RoutingRequest req) {
        if (req == null) {
            throw new IllegalArgumentException("Nothing to save");
        }
        RoutingProfile p = requireProfile(id);
        SubProducts sp = p.getSubProduct();
        if (!isBlank(req.subProductId()) && !sp.getId().equals(req.subProductId().trim())) {
            throw new IllegalArgumentException("The sub-product of a routing cannot be changed. Create a new routing instead.");
        }
        String name = cleanName(req.name());
        if (profileRepository.nameTaken(sp.getId(), name, id)) {
            throw new IllegalArgumentException("A routing named \"" + name + "\" already exists for "
                    + sp.getSubProductTitle());
        }
        String before = describe(p);
        p.setName(name);
        if (req.status() != null) {
            p.setStatus(req.status());
        }
        p.setUpdatedBy(actor());
        applyVendors(p, sp, req);
        p = profileRepository.save(p);
        audit(p.getId(), sp.getId(), "ROUTING_UPDATED", "Before: " + before + "\nAfter: " + describe(p));
        return toDto(p, assignmentRepository.countByProfile(id));
    }

    @Transactional
    public RoutingDto setProfileStatus(Long id, boolean status) {
        RoutingProfile p = requireProfile(id);
        p.setStatus(status);
        p.setUpdatedBy(actor());
        p = profileRepository.save(p);
        audit(p.getId(), p.getSubProduct().getId(), status ? "ROUTING_ON" : "ROUTING_OFF", "\"" + p.getName() + "\"");
        return toDto(p, assignmentRepository.countByProfile(id));
    }

    @Transactional
    public void deleteProfile(Long id) {
        RoutingProfile p = requireProfile(id);
        long assigned = assignmentRepository.countByProfile(id);
        if (assigned > 0) {
            throw new IllegalArgumentException(assigned + " account(s) are assigned to this routing. "
                    + "Move or remove them first (Manage button).");
        }
        audit(p.getId(), p.getSubProduct().getId(), "ROUTING_DELETED", describe(p));
        profileRepository.delete(p);
    }

    // =====================================================================
    // Assignments
    // =====================================================================

    @Transactional(readOnly = true)
    public List<AssignmentDto> listAssignments(Long profileId) {
        requireProfile(profileId);
        List<RoutingAssignment> rows = assignmentRepository.findByProfile(profileId);
        Map<String, Map<String, String>> names = namesByType(rows.stream()
                .map(a -> new AccountRef(a.getAccountType(), a.getAccountId())).toList());
        return rows.stream()
                .map(a -> new AssignmentDto(a.getAccountType(), a.getAccountId(),
                        names.getOrDefault(a.getAccountType(), Map.of()).getOrDefault(a.getAccountId(), "(not found)"),
                        a.getCreatedAt()))
                .toList();
    }

    /**
     * Every account of one type, with the routing it already has for this routing's sub-product (if any).
     * Used by the Manage window to pick accounts.
     */
    @Transactional(readOnly = true)
    public List<AccountOption> accountOptions(String subProductId, String type) {
        SubProducts sp = requireSubProduct(subProductId);
        String t = RoutingAccountDirectory.normalizeType(type);
        Map<String, RoutingAssignment> current = assignmentRepository.findBySubProductAndType(sp.getId(), t).stream()
                .collect(Collectors.toMap(RoutingAssignment::getAccountId, Function.identity(), (a, b) -> a));
        return accounts.list(t).stream()
                .map(a -> {
                    RoutingAssignment ra = current.get(a.id());
                    return new AccountOption(t, a.id(), a.name(), a.status(),
                            ra == null ? null : ra.getProfile().getId(),
                            ra == null ? null : ra.getProfile().getName());
                })
                .toList();
    }

    /** Assign accounts to a routing. An account that is on another routing of the same sub-product is moved here. */
    @Transactional
    public Map<String, Integer> addAssignments(Long profileId, List<AccountRef> refs) {
        RoutingProfile p = requireProfile(profileId);
        List<AccountRef> targets = cleanRefs(refs);
        if (targets.isEmpty()) {
            throw new IllegalArgumentException("Choose at least one account");
        }
        Map<String, Map<String, String>> names = namesByType(targets);
        int added = 0;
        int moved = 0;
        int already = 0;
        List<String> lines = new ArrayList<>();
        for (AccountRef r : targets) {
            if (!names.getOrDefault(r.type(), Map.of()).containsKey(r.id())) {
                throw new IllegalArgumentException("No " + r.type() + " account with id " + r.id());
            }
            RoutingAssignment a = assignmentRepository
                    .findForAccount(p.getSubProduct().getId(), r.type(), r.id()).orElse(null);
            if (a != null && a.getProfile().getId().equals(p.getId())) {
                already++;
                continue;
            }
            if (a != null) {
                lines.add(r.type() + " " + r.id() + " moved from \"" + a.getProfile().getName() + "\"");
                a.setProfile(p);
                a.setCreatedBy(actor());
                assignmentRepository.save(a);
                moved++;
            } else {
                a = new RoutingAssignment();
                a.setProfile(p);
                a.setSubProduct(p.getSubProduct());
                a.setAccountType(r.type());
                a.setAccountId(r.id());
                a.setCreatedBy(actor());
                assignmentRepository.save(a);
                lines.add(r.type() + " " + r.id());
                added++;
            }
        }
        if (added + moved > 0) {
            audit(p.getId(), p.getSubProduct().getId(), "ACCOUNTS_ASSIGNED",
                    "\"" + p.getName() + "\": " + summarize(lines));
        }
        return Map.of("added", added, "moved", moved, "already", already);
    }

    @Transactional
    public Map<String, Integer> removeAssignments(Long profileId, List<AccountRef> refs) {
        RoutingProfile p = requireProfile(profileId);
        List<AccountRef> targets = cleanRefs(refs);
        int removed = 0;
        List<String> lines = new ArrayList<>();
        for (AccountRef r : targets) {
            RoutingAssignment a = assignmentRepository
                    .findForAccount(p.getSubProduct().getId(), r.type(), r.id()).orElse(null);
            if (a != null && a.getProfile().getId().equals(p.getId())) {
                assignmentRepository.delete(a);
                lines.add(r.type() + " " + r.id());
                removed++;
            }
        }
        if (removed > 0) {
            audit(p.getId(), p.getSubProduct().getId(), "ACCOUNTS_REMOVED",
                    "\"" + p.getName() + "\": " + summarize(lines));
        }
        return Map.of("removed", removed);
    }

    // =====================================================================
    // Check an account (read only)
    // =====================================================================

    @Transactional(readOnly = true)
    public SimulationResult simulate(String subProductId, String type, String accountId, BigDecimal amount) {
        SubProducts sp = requireSubProduct(subProductId);
        String t = RoutingAccountDirectory.normalizeType(type);
        if (isBlank(accountId)) {
            throw new IllegalArgumentException("Choose the account");
        }
        String id = accountId.trim();
        String accountName = accounts.name(t, id);
        if (accountName == null) {
            throw new IllegalArgumentException("No " + t + " account with id " + id);
        }
        String label = accountName.isBlank() ? id : accountName + " (" + id + ")";
        String defaultVendor = defaultVendorName(sp.getId());

        RoutingAssignment a = assignmentRepository.findForAccount(sp.getId(), t, id).orElse(null);
        if (a == null) {
            return new SimulationResult(label, null, null, List.of(), null, true, defaultVendor,
                    label + " has no routing for " + sp.getSubProductTitle()
                            + ". Transactions use the default Vendor Routing" + defaultSuffix(defaultVendor) + ".");
        }
        RoutingProfile p = requireProfile(a.getProfile().getId());
        if (!Boolean.TRUE.equals(p.getStatus())) {
            return new SimulationResult(label, p.getId(), p.getName(), List.of(), null, true, defaultVendor,
                    "Routing \"" + p.getName() + "\" is switched off, so the default Vendor Routing"
                            + defaultSuffix(defaultVendor) + " is used.");
        }
        List<SimulationVendor> rows = new ArrayList<>();
        String chosen = null;
        for (RoutingProfileVendor pv : p.getVendors()) {
            String reason = ineligibleReason(sp.getId(), pv, amount);
            boolean ok = reason == null;
            if (ok && chosen == null) {
                chosen = pv.getVendor().getVendorName();
            }
            rows.add(new SimulationVendor(pv.getVendor().getId(), pv.getVendor().getVendorName(), pv.getPriority(),
                    ok, ok ? "Can serve this" : reason));
        }
        String message = chosen != null
                ? "Would use " + chosen + ". (This check does not count what each vendor has already taken today, "
                + "this month or this year. Real transactions also check those limits once the Routing Engine is on.)"
                : "No vendor in this routing can serve this right now, so the transaction would be refused.";
        return new SimulationResult(label, p.getId(), p.getName(), rows, chosen, false, defaultVendor, message);
    }

    // =====================================================================
    // Coverage: which accounts have a routing (read only)
    // =====================================================================

    private static final Map<String, String> TYPE_PLURAL = Map.of(
            "RT", "retailers", "DT", "distributors", "PT", "partners", "SD", "super distributors", "WL", "white labels");

    /** For every sub-product: its default vendors, how many routings it has, and per account type who is covered. */
    @Transactional(readOnly = true)
    public List<CoverageRow> coverage() {
        Map<String, Long> totals = new LinkedHashMap<>();
        for (String t : RoutingAccountDirectory.TYPES) {
            totals.put(t, accounts.count(t));
        }
        Map<String, Map<String, Long>> covered = new HashMap<>();
        for (Object[] r : assignmentRepository.countPerSubProductAndType()) {
            covered.computeIfAbsent(String.valueOf(r[0]), k -> new HashMap<>()).put(String.valueOf(r[1]), (Long) r[2]);
        }
        Map<String, Long> routings = new HashMap<>();
        for (Object[] r : profileRepository.countPerSubProduct()) {
            routings.put(String.valueOf(r[0]), (Long) r[1]);
        }
        List<CoverageRow> out = new ArrayList<>();
        List<SubProducts> all = subProductsRepository.findAll().stream()
                .sorted(Comparator.comparing(SubProducts::getId)).toList();
        for (SubProducts sp : all) {
            Map<String, Long> c = covered.getOrDefault(sp.getId(), Map.of());
            List<CoverageCount> counts = RoutingAccountDirectory.TYPES.stream()
                    .map(t -> new CoverageCount(t, totals.get(t), Math.min(totals.get(t), c.getOrDefault(t, 0L))))
                    .toList();
            List<String> defaults = defaultVendors(sp.getId()).stream()
                    .map(v -> v.getVendorName() + (Boolean.TRUE.equals(v.getActive()) ? "" : " (inactive)"))
                    .toList();
            out.add(new CoverageRow(sp.getId(), sp.getSubProductTitle(),
                    sp.getProduct() == null ? "" : sp.getProduct().getName(), Boolean.TRUE.equals(sp.getIsActive()),
                    defaults, routings.getOrDefault(sp.getId(), 0L), counts));
        }
        return out;
    }

    /** Accounts of one type that have no routing for this sub-product (they use the default Vendor Routing). */
    @Transactional(readOnly = true)
    public List<AccountOption> unassigned(String subProductId, String type) {
        return accountOptions(subProductId, type).stream().filter(a -> a.routingId() == null).toList();
    }

    // =====================================================================
    // First-time setup: a "Default" routing that copies the Vendor Routing master
    // =====================================================================

    /**
     * For each chosen sub-product: links the vendors of the old Vendor Routing master (priority 1, 2, 3), creates a
     * "&lt;sub-product&gt; - Default" routing with those vendors in the same order and no limits, and assigns every
     * account of the chosen types that has no routing yet. Accounts that already have a routing, and existing
     * routings, are never changed. With dryRun nothing is saved; the lines say what would happen.
     */
    @Transactional
    public SeedResult seedDefaults(boolean dryRun, SeedRequest req) {
        List<String> ids = req == null || req.subProductIds() == null ? List.of()
                : req.subProductIds().stream().filter(s -> !isBlank(s)).map(String::trim).distinct().toList();
        if (ids.isEmpty()) {
            throw new IllegalArgumentException("Choose at least one sub-product");
        }
        List<String> types = req.accountTypes() == null || req.accountTypes().isEmpty()
                ? RoutingAccountDirectory.TYPES
                : req.accountTypes().stream().map(RoutingAccountDirectory::normalizeType).distinct().toList();
        Map<String, List<RoutingAccountDirectory.Account>> byType = new HashMap<>();
        for (String t : types) {
            byType.put(t, accounts.list(t));
        }
        List<SubProducts> chosen = new ArrayList<>();
        for (String id : ids) {
            chosen.add(requireSubProduct(id));
        }
        List<String> lines = new ArrayList<>();
        int[] counts = new int[3]; // links, routings, assignments
        for (SubProducts sp : chosen) {
            seedSubProduct(sp, types, byType, dryRun, lines, counts);
        }
        if (dryRun) {
            lines.add("This is only a preview: nothing was saved.");
        }
        return new SeedResult(dryRun, lines, counts[0], counts[1], counts[2]);
    }

    private void seedSubProduct(SubProducts sp, List<String> types,
                                Map<String, List<RoutingAccountDirectory.Account>> byType, boolean dryRun,
                                List<String> lines, int[] counts) {
        String label = sp.getSubProductTitle() + " (" + sp.getId() + ")";
        List<Vendors> master = defaultVendors(sp.getId());
        if (master.isEmpty()) {
            lines.add(label + ": has no vendor in the Vendor Routing master, skipped.");
            return;
        }

        // 1. the vendor links
        List<Vendors> usable = new ArrayList<>();
        for (Vendors v : master) {
            if (!Boolean.TRUE.equals(v.getActive())) {
                lines.add(label + ": " + v.getVendorName() + " is inactive, left out.");
                continue;
            }
            if (v.getProduct() == null || sp.getProduct() == null
                    || !Objects.equals(v.getProduct().getId(), sp.getProduct().getId())) {
                lines.add(label + ": " + v.getVendorName() + " belongs to another product, left out.");
                continue;
            }
            RoutingProductVendor link = linkRepository.findLink(sp.getId(), v.getId()).orElse(null);
            if (link == null) {
                counts[0]++;
                lines.add(label + ": link vendor " + v.getVendorName());
                if (!dryRun) {
                    link = new RoutingProductVendor();
                    link.setSubProduct(sp);
                    link.setVendor(v);
                    link.setEnabled(true);
                    link.setCreatedBy(actor());
                    linkRepository.save(link);
                    audit(null, sp.getId(), "LINK_ADDED",
                            v.getVendorName() + " → " + sp.getSubProductTitle() + " (set up defaults)");
                }
            } else if (!Boolean.TRUE.equals(link.getEnabled())) {
                lines.add(label + ": " + v.getVendorName() + " is switched off in the Product Vendors tab, left out.");
                continue;
            }
            usable.add(v);
        }
        if (usable.isEmpty()) {
            lines.add(label + ": no default vendor can be used, skipped.");
            return;
        }

        // 2. the default routing
        String name = defaultRoutingName(sp);
        RoutingProfile target = profileRepository.findAllWithVendors(sp.getId()).stream()
                .filter(p -> p.getName().equalsIgnoreCase(name)).findFirst().orElse(null);
        if (target != null) {
            List<String> has = target.getVendors().stream()
                    .filter(pv -> Boolean.TRUE.equals(pv.getEnabled()))
                    .sorted(Comparator.comparing(RoutingProfileVendor::getPriority))
                    .map(pv -> pv.getVendor().getId()).toList();
            List<String> want = usable.stream().map(Vendors::getId).toList();
            if (!has.equals(want)) {
                lines.add(label + ": \"" + name + "\" already exists but its vendors are not the same as the Vendor "
                        + "Routing master (" + usable.stream().map(Vendors::getVendorName).collect(Collectors.joining(" > "))
                        + "), so no accounts were assigned to it. Fix it in the Routings tab, or assign accounts there.");
                return;
            }
            lines.add(label + ": \"" + name + "\" already exists with the same vendors as the master"
                    + (Boolean.TRUE.equals(target.getStatus()) ? "." : " (it is switched off, so its accounts use the default)."));
        } else {
            counts[1]++;
            lines.add(label + ": create routing \"" + name + "\" with "
                    + usable.stream().map(Vendors::getVendorName).collect(Collectors.joining(" > "))
                    + " (same order as the Vendor Routing master, no limits)");
            if (!dryRun) {
                RoutingProfile p = new RoutingProfile();
                p.setSubProduct(sp);
                p.setName(name);
                p.setStatus(true);
                p.setCreatedBy(actor());
                p.setUpdatedBy(actor());
                List<RoutingVendorRequest> vendors = usable.stream()
                        .map(v -> new RoutingVendorRequest(v.getId(), true, null, null, null, null, null, null, null, null))
                        .toList();
                applyVendors(p, sp, new RoutingRequest(sp.getId(), name, true, 0, 0, vendors));
                target = profileRepository.save(p);
                audit(target.getId(), sp.getId(), "ROUTING_CREATED", "Set up defaults: " + describe(target));
            }
        }

        // 3. every account of the chosen types that has no routing for this sub-product
        int assigned = 0;
        List<String> parts = new ArrayList<>();
        List<RoutingAssignment> rows = new ArrayList<>();
        for (String t : types) {
            Set<String> have = assignmentRepository.findBySubProductAndType(sp.getId(), t).stream()
                    .map(RoutingAssignment::getAccountId).collect(Collectors.toSet());
            List<RoutingAccountDirectory.Account> fresh = byType.getOrDefault(t, List.of()).stream()
                    .filter(a -> !have.contains(a.id())).toList();
            if (fresh.isEmpty()) {
                continue;
            }
            assigned += fresh.size();
            parts.add(fresh.size() + " " + TYPE_PLURAL.getOrDefault(t, t));
            if (!dryRun && target != null) {
                for (RoutingAccountDirectory.Account acc : fresh) {
                    RoutingAssignment a = new RoutingAssignment();
                    a.setProfile(target);
                    a.setSubProduct(sp);
                    a.setAccountType(t);
                    a.setAccountId(acc.id());
                    a.setCreatedBy(actor());
                    rows.add(a);
                }
            }
        }
        if (assigned == 0) {
            lines.add(label + ": every account of the chosen types already has a routing.");
            return;
        }
        counts[2] += assigned;
        lines.add(label + ": assign " + String.join(", ", parts) + " with no routing to \"" + name + "\"");
        if (!dryRun && target != null) {
            assignmentRepository.saveAll(rows);
            audit(target.getId(), sp.getId(), "ACCOUNTS_ASSIGNED",
                    "\"" + name + "\" (set up defaults): " + String.join(", ", parts));
        }
    }

    private static String defaultRoutingName(SubProducts sp) {
        String title = sp.getSubProductTitle() == null || sp.getSubProductTitle().isBlank()
                ? sp.getId() : sp.getSubProductTitle().trim().replaceAll("\\s+", " ");
        if (title.length() > 85) {
            title = title.substring(0, 85).trim();
        }
        return title + " - Default";
    }

    // =====================================================================
    // History
    // =====================================================================

    @Transactional(readOnly = true)
    public PageResult<AuditDto> audit(Long profileId, int page, int size) {
        Page<RoutingAudit> rows = auditRepository.search(profileId,
                PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 100)));
        return new PageResult<>(rows.map(a -> new AuditDto(a.getId(), a.getProfileId(), a.getSubProductId(),
                a.getAction(), a.getActor(), a.getDetails(), a.getCreatedAt())).getContent(),
                rows.getTotalElements(), rows.getNumber(), rows.getSize());
    }

    /** Write a history line. Used by this service and by the switches. */
    @Transactional
    public void audit(Long profileId, String subProductId, String action, String details) {
        RoutingAudit a = new RoutingAudit();
        a.setProfileId(profileId);
        a.setSubProductId(subProductId);
        a.setAction(action);
        a.setActor(actor());
        a.setDetails(details);
        auditRepository.save(a);
    }

    // =====================================================================
    // Helpers
    // =====================================================================

    /** Why a vendor of a routing cannot serve this amount, or null when it can. Limits per period are not counted here. */
    String ineligibleReason(String subProductId, RoutingProfileVendor pv, BigDecimal amount) {
        Vendors v = pv.getVendor();
        if (!Boolean.TRUE.equals(pv.getEnabled())) {
            return "Switched off in this routing";
        }
        if (!Boolean.TRUE.equals(v.getActive())) {
            return "Vendor is inactive (Vendor Setup)";
        }
        RoutingProductVendor link = linkRepository.findLink(subProductId, v.getId()).orElse(null);
        if (link == null) {
            return "Not linked to this sub-product (Product Vendors tab)";
        }
        if (!Boolean.TRUE.equals(link.getEnabled())) {
            return "Switched off in the Product Vendors tab";
        }
        if (amount != null) {
            if (pv.getMinAmount() != null && amount.compareTo(pv.getMinAmount()) < 0) {
                return "Amount is below this vendor's minimum (" + plain(pv.getMinAmount()) + ")";
            }
            if (pv.getMaxAmount() != null && amount.compareTo(pv.getMaxAmount()) > 0) {
                return "Amount is above this vendor's maximum (" + plain(pv.getMaxAmount()) + ")";
            }
        }
        return null;
    }

    /** The vendor the old (default) Vendor Routing would pick: first active of priority 1, 2, 3. */
    String defaultVendorName(String subProductId) {
        try {
            VendorRouting vr = vendorRoutingRepository.findBySubProductId(subProductId);
            if (vr == null) {
                return null;
            }
            for (Vendors v : Arrays.asList(vr.getRoutingPriority1(), vr.getRoutingPriority2(), vr.getRoutingPriority3())) {
                if (v != null && Boolean.TRUE.equals(v.getActive())) {
                    return v.getVendorName();
                }
            }
        } catch (Exception e) {
            log.warn("[ROUTING] Could not read default Vendor Routing for subProductId={}: {}", subProductId, e.getMessage());
        }
        return null;
    }

    /** The vendors of the old Vendor Routing master for this sub-product, priority 1, 2, 3 (no duplicates). */
    List<Vendors> defaultVendors(String subProductId) {
        List<Vendors> out = new ArrayList<>();
        try {
            VendorRouting vr = vendorRoutingRepository.findBySubProductId(subProductId);
            if (vr != null) {
                for (Vendors v : Arrays.asList(vr.getRoutingPriority1(), vr.getRoutingPriority2(), vr.getRoutingPriority3())) {
                    if (v != null && out.stream().noneMatch(o -> o.getId().equals(v.getId()))) {
                        out.add(v);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[ROUTING] Could not read default Vendor Routing for subProductId={}: {}", subProductId, e.getMessage());
        }
        return out;
    }

    private void applyVendors(RoutingProfile p, SubProducts sp, RoutingRequest req) {
        int retry = req.retryCount() == null ? 3 : req.retryCount();
        int wait = req.retryWaitSeconds() == null ? 3 : req.retryWaitSeconds();
        if (retry < 0 || retry > MAX_RETRY_COUNT) {
            throw new IllegalArgumentException("Retries must be between 0 and " + MAX_RETRY_COUNT);
        }
        if (wait < 0 || wait > MAX_RETRY_WAIT_SECONDS) {
            throw new IllegalArgumentException("Wait between attempts must be between 0 and "
                    + MAX_RETRY_WAIT_SECONDS + " seconds");
        }
        List<RoutingVendorRequest> list = req.vendors() == null ? List.of() : req.vendors();
        if (list.isEmpty()) {
            throw new IllegalArgumentException("Vendor 1 is required");
        }
        if (list.size() > MAX_VENDORS) {
            throw new IllegalArgumentException("A routing can have at most " + MAX_VENDORS + " vendors");
        }
        Set<String> seen = new HashSet<>();
        List<RoutingProfileVendor> built = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            RoutingVendorRequest rv = list.get(i);
            String slot = "Vendor " + (i + 1);
            if (rv == null || isBlank(rv.vendorId())) {
                throw new IllegalArgumentException(slot + " is not selected. Remove the empty row.");
            }
            Vendors vendor = requireVendor(rv.vendorId().trim());
            if (!seen.add(vendor.getId())) {
                throw new IllegalArgumentException(slot + ": the same vendor is chosen more than once");
            }
            if (!Boolean.TRUE.equals(vendor.getActive())) {
                throw new IllegalArgumentException(slot + " (" + vendor.getVendorName() + ") is inactive");
            }
            RoutingProductVendor link = linkRepository.findLink(sp.getId(), vendor.getId()).orElse(null);
            if (link == null) {
                throw new IllegalArgumentException(slot + " (" + vendor.getVendorName() + ") is not linked to "
                        + sp.getSubProductTitle() + ". Link it in the Product Vendors tab first.");
            }
            if (!Boolean.TRUE.equals(link.getEnabled())) {
                throw new IllegalArgumentException(slot + " (" + vendor.getVendorName() + ") is switched off for "
                        + sp.getSubProductTitle() + " in the Product Vendors tab");
            }
            boolean enabled = rv.enabled() == null || rv.enabled();
            if (i == 0 && !enabled) {
                throw new IllegalArgumentException("Vendor 1 must be switched on");
            }
            BigDecimal min = rv.minAmount();
            BigDecimal max = rv.maxAmount();
            if (min != null && min.signum() < 0) {
                throw new IllegalArgumentException(slot + ": minimum amount cannot be negative");
            }
            if (max != null && max.signum() <= 0) {
                throw new IllegalArgumentException(slot + ": maximum amount must be more than zero");
            }
            if (min != null && max != null && min.compareTo(max) >= 0) {
                throw new IllegalArgumentException(slot + ": minimum amount must be less than the maximum");
            }
            requireCountLimit(slot, "daily", rv.dailyTransactionLimit());
            requireCountLimit(slot, "monthly", rv.monthlyTransactionLimit());
            requireCountLimit(slot, "yearly", rv.yearlyTransactionLimit());
            requireAmountLimit(slot, "daily", rv.dailyAmountLimit());
            requireAmountLimit(slot, "monthly", rv.monthlyAmountLimit());
            requireAmountLimit(slot, "yearly", rv.yearlyAmountLimit());
            requireNotSmaller(slot, "monthly", "daily", rv.monthlyTransactionLimit(), rv.dailyTransactionLimit());
            requireNotSmaller(slot, "yearly", "monthly", rv.yearlyTransactionLimit(), rv.monthlyTransactionLimit());
            requireNotSmaller(slot, "yearly", "daily", rv.yearlyTransactionLimit(), rv.dailyTransactionLimit());
            requireNotSmaller(slot, "monthly", "daily", rv.monthlyAmountLimit(), rv.dailyAmountLimit());
            requireNotSmaller(slot, "yearly", "monthly", rv.yearlyAmountLimit(), rv.monthlyAmountLimit());
            requireNotSmaller(slot, "yearly", "daily", rv.yearlyAmountLimit(), rv.dailyAmountLimit());

            RoutingProfileVendor pv = new RoutingProfileVendor();
            pv.setVendor(vendor);
            pv.setPriority(i + 1);
            pv.setEnabled(enabled);
            pv.setMinAmount(min);
            pv.setMaxAmount(max);
            pv.setDailyTransactionLimit(rv.dailyTransactionLimit());
            pv.setDailyAmountLimit(rv.dailyAmountLimit());
            pv.setMonthlyTransactionLimit(rv.monthlyTransactionLimit());
            pv.setMonthlyAmountLimit(rv.monthlyAmountLimit());
            pv.setYearlyTransactionLimit(rv.yearlyTransactionLimit());
            pv.setYearlyAmountLimit(rv.yearlyAmountLimit());
            built.add(pv);
        }
        p.setRetryCount(retry);
        p.setRetryWaitSeconds(wait);
        p.getVendors().clear();
        // Flush the removal first so the new rows never clash with the old ones.
        if (p.getId() != null) {
            profileRepository.saveAndFlush(p);
        }
        built.forEach(p::addVendor);
    }

    private static void requireCountLimit(String slot, String period, Integer limit) {
        if (limit != null && limit < 1) {
            throw new IllegalArgumentException(slot + ": " + period
                    + " transaction limit must be at least 1 (or empty for no limit)");
        }
    }

    private static void requireAmountLimit(String slot, String period, BigDecimal limit) {
        if (limit != null && limit.signum() <= 0) {
            throw new IllegalArgumentException(slot + ": " + period
                    + " amount limit must be more than zero (or empty for no limit)");
        }
    }

    private static <T extends Comparable<T>> void requireNotSmaller(String slot, String longer, String shorter,
                                                                     T longerLimit, T shorterLimit) {
        if (longerLimit != null && shorterLimit != null && longerLimit.compareTo(shorterLimit) < 0) {
            throw new IllegalArgumentException(slot + ": the " + longer + " limit cannot be smaller than the "
                    + shorter + " limit");
        }
    }

    private String describe(RoutingProfile p) {
        String vendors = p.getVendors().stream()
                .sorted(Comparator.comparing(RoutingProfileVendor::getPriority))
                .map(v -> v.getPriority() + ". " + v.getVendor().getVendorName()
                        + (Boolean.TRUE.equals(v.getEnabled()) ? "" : " (off)") + limits(v))
                .collect(Collectors.joining(", "));
        return "\"" + p.getName() + "\" [" + (Boolean.TRUE.equals(p.getStatus()) ? "on" : "off") + "] vendors: "
                + vendors + "; retries " + p.getRetryCount() + " x " + p.getRetryWaitSeconds() + "s";
    }

    private static String limits(RoutingProfileVendor v) {
        List<String> parts = new ArrayList<>();
        if (v.getMinAmount() != null) parts.add("min " + plain(v.getMinAmount()));
        if (v.getMaxAmount() != null) parts.add("max " + plain(v.getMaxAmount()));
        if (v.getDailyTransactionLimit() != null) parts.add("daily " + v.getDailyTransactionLimit() + " txns");
        if (v.getDailyAmountLimit() != null) parts.add("daily " + plain(v.getDailyAmountLimit()));
        if (v.getMonthlyTransactionLimit() != null) parts.add("monthly " + v.getMonthlyTransactionLimit() + " txns");
        if (v.getMonthlyAmountLimit() != null) parts.add("monthly " + plain(v.getMonthlyAmountLimit()));
        if (v.getYearlyTransactionLimit() != null) parts.add("yearly " + v.getYearlyTransactionLimit() + " txns");
        if (v.getYearlyAmountLimit() != null) parts.add("yearly " + plain(v.getYearlyAmountLimit()));
        return parts.isEmpty() ? "" : " (" + String.join(", ", parts) + ")";
    }

    private RoutingDto toDto(RoutingProfile p, long assigned) {
        List<RoutingVendorDto> vendors = p.getVendors().stream()
                .sorted(Comparator.comparing(RoutingProfileVendor::getPriority))
                .map(v -> new RoutingVendorDto(v.getVendor().getId(), v.getVendor().getVendorName(), v.getPriority(),
                        Boolean.TRUE.equals(v.getEnabled()), Boolean.TRUE.equals(v.getVendor().getActive()),
                        v.getMinAmount(), v.getMaxAmount(), v.getDailyTransactionLimit(), v.getDailyAmountLimit(),
                        v.getMonthlyTransactionLimit(), v.getMonthlyAmountLimit(), v.getYearlyTransactionLimit(),
                        v.getYearlyAmountLimit()))
                .toList();
        SubProducts sp = p.getSubProduct();
        return new RoutingDto(p.getId(), sp.getId(), sp.getSubProductTitle(),
                sp.getProduct() == null ? "" : sp.getProduct().getName(), p.getName(),
                Boolean.TRUE.equals(p.getStatus()), p.getRetryCount() == null ? 0 : p.getRetryCount(),
                p.getRetryWaitSeconds() == null ? 0 : p.getRetryWaitSeconds(), vendors, assigned,
                p.getCreatedAt(), p.getUpdatedAt(), p.getUpdatedBy());
    }

    private ProductVendorDto toDto(RoutingProductVendor l) {
        return new ProductVendorDto(l.getId(), l.getSubProduct().getId(), l.getSubProduct().getSubProductTitle(),
                l.getVendor().getId(), l.getVendor().getVendorName(), Boolean.TRUE.equals(l.getVendor().getActive()),
                Boolean.TRUE.equals(l.getEnabled()),
                profileRepository.countVendorUse(l.getSubProduct().getId(), l.getVendor().getId()));
    }

    private Map<Long, Long> assignmentCounts() {
        Map<Long, Long> out = new HashMap<>();
        for (Object[] r : assignmentRepository.countPerProfile()) {
            out.put((Long) r[0], (Long) r[1]);
        }
        return out;
    }

    private Map<String, Map<String, String>> namesByType(List<AccountRef> refs) {
        Map<String, List<String>> byType = refs.stream()
                .collect(Collectors.groupingBy(AccountRef::type, Collectors.mapping(AccountRef::id, Collectors.toList())));
        Map<String, Map<String, String>> out = new HashMap<>();
        byType.forEach((t, ids) -> out.put(t, accounts.names(t, ids)));
        return out;
    }

    private static List<AccountRef> cleanRefs(List<AccountRef> refs) {
        if (refs == null) {
            return List.of();
        }
        LinkedHashSet<AccountRef> out = new LinkedHashSet<>();
        for (AccountRef r : refs) {
            if (r == null || isBlank(r.id())) {
                throw new IllegalArgumentException("An account in the list has no id");
            }
            out.add(new AccountRef(RoutingAccountDirectory.normalizeType(r.type()), r.id().trim()));
        }
        return new ArrayList<>(out);
    }

    private static String summarize(List<String> lines) {
        if (lines.size() <= 20) {
            return String.join(", ", lines);
        }
        return String.join(", ", lines.subList(0, 20)) + " and " + (lines.size() - 20) + " more";
    }

    private SubProducts requireSubProduct(String id) {
        if (isBlank(id)) {
            throw new IllegalArgumentException("Sub-product is required");
        }
        return subProductsRepository.findById(id.trim())
                .orElseThrow(() -> new IllegalArgumentException("Sub-product " + id + " not found"));
    }

    private Vendors requireVendor(String id) {
        return vendorRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Vendor " + id + " not found"));
    }

    private RoutingProfile requireProfile(Long id) {
        if (id == null) {
            throw new IllegalArgumentException("Routing is required");
        }
        return profileRepository.findByIdWithVendors(id)
                .orElseThrow(() -> new IllegalArgumentException("Routing not found"));
    }

    private static String cleanName(String name) {
        String n = name == null ? "" : name.trim().replaceAll("\\s+", " ");
        if (n.length() < 2 || n.length() > 100) {
            throw new IllegalArgumentException("Routing name must be 2 to 100 characters");
        }
        return n;
    }

    private static String defaultSuffix(String vendor) {
        return vendor == null ? "" : " (" + vendor + ")";
    }

    static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String blankToNull(String s) {
        return isBlank(s) ? null : s.trim();
    }

    static String actor() {
        String fromToken = RoutingActor.get();
        if (fromToken != null && !fromToken.isBlank()) {
            return fromToken;
        }
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.isAuthenticated() && auth.getName() != null
                    && !"anonymousUser".equals(auth.getName())) {
                return auth.getName();
            }
        } catch (Exception ignored) {
            // fall through
        }
        return "admin";
    }
}
