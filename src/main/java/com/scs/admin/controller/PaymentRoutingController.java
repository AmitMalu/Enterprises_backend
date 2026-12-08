package com.scs.admin.controller;

import com.scs.admin.dto.routing.RoutingDtos.*;
import com.scs.admin.response.CommonResponse;
import com.scs.admin.service.routing.RoutingAccountDirectory;
import com.scs.admin.service.routing.RoutingActor;
import com.scs.admin.util.JwtUtil;
import jakarta.servlet.http.HttpServletRequest;
import com.scs.admin.service.routing.RoutingConfigService;
import com.scs.admin.service.routing.RoutingSwitchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Payment Vendor Routing (admin page). Configuration only: until the Routing Engine is switched on (Step 2),
 * nothing saved here changes how a transaction picks its vendor.
 */
@Slf4j
@RestController
@RequestMapping("/api/payment-routing")
@RequiredArgsConstructor
public class PaymentRoutingController {

    private final RoutingConfigService service;
    private final RoutingSwitchService switches;
    private final RoutingAccountDirectory directory;
    private final JwtUtil jwtUtil;
    private final HttpServletRequest request;

    // ---- dropdowns ----
    @GetMapping("/sub-products")
    public ResponseEntity<CommonResponse<List<SubProductOption>>> subProducts() {
        return ok(service::subProducts);
    }

    @GetMapping("/vendors")
    public ResponseEntity<CommonResponse<List<VendorOption>>> vendors(@RequestParam String subProductId) {
        return ok(() -> service.vendorsFor(subProductId));
    }

    // ---- product vendors ----
    @GetMapping("/product-vendors")
    public ResponseEntity<CommonResponse<List<ProductVendorDto>>> productVendors(
            @RequestParam(required = false) String subProductId) {
        return ok(() -> service.listProductVendors(subProductId));
    }

    @PostMapping("/product-vendors")
    public ResponseEntity<CommonResponse<ProductVendorDto>> saveProductVendor(@RequestBody ProductVendorRequest request) {
        return ok(() -> service.saveProductVendor(request));
    }

    @DeleteMapping("/product-vendors/{id}")
    public ResponseEntity<CommonResponse<Void>> removeProductVendor(@PathVariable Long id) {
        return ok(() -> {
            service.removeProductVendor(id);
            return null;
        });
    }

    // ---- routings ----
    @GetMapping
    public ResponseEntity<CommonResponse<List<RoutingDto>>> list(@RequestParam(required = false) String subProductId) {
        return ok(() -> service.listProfiles(subProductId));
    }

    @GetMapping("/{id}")
    public ResponseEntity<CommonResponse<RoutingDto>> get(@PathVariable Long id) {
        return ok(() -> service.getProfile(id));
    }

    @PostMapping
    public ResponseEntity<CommonResponse<RoutingDto>> create(@RequestBody RoutingRequest request) {
        return ok(() -> service.createProfile(request));
    }

    @PutMapping("/{id}")
    public ResponseEntity<CommonResponse<RoutingDto>> update(@PathVariable Long id, @RequestBody RoutingRequest request) {
        return ok(() -> service.updateProfile(id, request));
    }

    @PatchMapping("/{id}/status")
    public ResponseEntity<CommonResponse<RoutingDto>> status(@PathVariable Long id, @RequestParam boolean value) {
        return ok(() -> service.setProfileStatus(id, value));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<CommonResponse<Void>> delete(@PathVariable Long id) {
        return ok(() -> {
            service.deleteProfile(id);
            return null;
        });
    }

    // ---- assignments ----
    @GetMapping("/{id}/assignments")
    public ResponseEntity<CommonResponse<List<AssignmentDto>>> assignments(@PathVariable Long id) {
        return ok(() -> service.listAssignments(id));
    }

    @PostMapping("/{id}/assignments")
    public ResponseEntity<CommonResponse<Map<String, Integer>>> assign(@PathVariable Long id,
                                                                       @RequestBody AssignmentRequest request) {
        return ok(() -> service.addAssignments(id, request == null ? null : request.accounts()));
    }

    @PostMapping("/{id}/assignments/remove")
    public ResponseEntity<CommonResponse<Map<String, Integer>>> unassign(@PathVariable Long id,
                                                                         @RequestBody AssignmentRequest request) {
        return ok(() -> service.removeAssignments(id, request == null ? null : request.accounts()));
    }

    @GetMapping("/accounts")
    public ResponseEntity<CommonResponse<List<AccountOption>>> accounts(@RequestParam String subProductId,
                                                                        @RequestParam String type) {
        return ok(() -> service.accountOptions(subProductId, type));
    }

    /** All accounts of one type (for the pilot and menu-rule lists). */
    @GetMapping("/account-list")
    public ResponseEntity<CommonResponse<List<RoutingAccountDirectory.Account>>> accountList(@RequestParam String type) {
        return ok(() -> directory.list(type));
    }

    // ---- check an account ----
    @GetMapping("/simulate")
    public ResponseEntity<CommonResponse<SimulationResult>> simulate(@RequestParam String subProductId,
                                                                     @RequestParam String type,
                                                                     @RequestParam String accountId,
                                                                     @RequestParam(required = false) BigDecimal amount) {
        return ok(() -> service.simulate(subProductId, type, accountId, amount));
    }

    // ---- coverage and first-time setup ----
    @GetMapping("/coverage")
    public ResponseEntity<CommonResponse<List<CoverageRow>>> coverage() {
        return ok(service::coverage);
    }

    @GetMapping("/unassigned")
    public ResponseEntity<CommonResponse<List<AccountOption>>> unassigned(@RequestParam String subProductId,
                                                                          @RequestParam String type) {
        return ok(() -> service.unassigned(subProductId, type));
    }

    /** dryRun=true (default) only previews; dryRun=false saves. */
    @PostMapping("/seed-defaults")
    public ResponseEntity<CommonResponse<SeedResult>> seedDefaults(@RequestParam(defaultValue = "true") boolean dryRun,
                                                                   @RequestBody SeedRequest request) {
        return ok(() -> service.seedDefaults(dryRun, request));
    }

    // ---- engine ----
    @GetMapping("/engine")
    public ResponseEntity<CommonResponse<EngineStatus>> engine() {
        return ok(switches::engineStatus);
    }

    @PostMapping("/engine")
    public ResponseEntity<CommonResponse<EngineStatus>> saveEngine(@RequestBody EngineRequest request) {
        return ok(() -> switches.saveEngine(request));
    }

    @GetMapping("/engine/attempts")
    public ResponseEntity<CommonResponse<PageResult<AttemptRow>>> attempts(@RequestParam(defaultValue = "0") int page,
                                                                           @RequestParam(defaultValue = "20") int size) {
        return ok(() -> switches.attempts(page, size));
    }

    // ---- menu rules ----
    @GetMapping("/menu-rules")
    public ResponseEntity<CommonResponse<MenuRulesStatus>> menuRules() {
        return ok(switches::menuStatus);
    }

    @PostMapping("/menu-rules")
    public ResponseEntity<CommonResponse<MenuRulesStatus>> saveMenuRules(@RequestBody MenuRulesRequest request) {
        return ok(() -> switches.saveMenu(request));
    }

    // ---- history ----
    @GetMapping("/audit")
    public ResponseEntity<CommonResponse<PageResult<AuditDto>>> audit(@RequestParam(required = false) Long routingId,
                                                                      @RequestParam(defaultValue = "0") int page,
                                                                      @RequestParam(defaultValue = "20") int size) {
        return ok(() -> service.audit(routingId, page, size));
    }

    /** The logged-in user's name from the login token, for the History tab; null when there is no valid token. */
    private String currentUser() {
        try {
            String header = request.getHeader("Authorization");
            if (header != null && header.startsWith("Bearer ")) {
                String token = header.substring(7);
                if (jwtUtil.validateToken(token)) {
                    return jwtUtil.extractUsername(token);
                }
            }
        } catch (Exception e) {
            log.debug("[ROUTING] Could not read the user from the token: {}", e.getMessage());
        }
        // Same source as the editedBy / createdBy fields of the other admin screens.
        String fromPage = request.getHeader("X-Admin-User");
        if (fromPage != null && !fromPage.isBlank()) {
            String name = fromPage.trim();
            return name.length() > 150 ? name.substring(0, 150) : name;
        }
        return null;
    }

    /** Runs the action and wraps it: a validation problem comes back as 400 with a clear message. */
    private <T> ResponseEntity<CommonResponse<T>> ok(Supplier<T> action) {
        RoutingActor.set(currentUser());
        try {
            return ResponseEntity.ok(new CommonResponse<>(200, "Success", action.get()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(new CommonResponse<>(400, e.getMessage(), null));
        } catch (DataIntegrityViolationException e) {
            log.warn("[ROUTING] Save refused by the database: {}", e.getMostSpecificCause().getMessage());
            return ResponseEntity.badRequest().body(new CommonResponse<>(400,
                    "This was changed by someone else at the same time. Reload and try again.", null));
        } finally {
            RoutingActor.clear();
        }
    }
}
