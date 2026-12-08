package com.scs.admin.dto.routing;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** Request and response shapes for Payment Vendor Routing (admin page). */
public final class RoutingDtos {

    private RoutingDtos() {
    }

    // ---- lookups for the dropdowns ----
    public record SubProductOption(String id, String title, String code, Short productId, String productName,
                                   boolean active) {
    }

    public record VendorOption(String id, String name, String code, boolean active, boolean linked) {
    }

    // ---- which vendor may serve which sub-product ----
    public record ProductVendorRequest(String subProductId, String vendorId, Boolean enabled) {
    }

    public record ProductVendorDto(Long id, String subProductId, String subProductTitle, String vendorId,
                                   String vendorName, boolean vendorActive, boolean enabled, long usedInRoutings) {
    }

    // ---- a routing ----
    public record RoutingVendorRequest(String vendorId, Boolean enabled, BigDecimal minAmount, BigDecimal maxAmount,
                                       Integer dailyTransactionLimit, BigDecimal dailyAmountLimit,
                                       Integer monthlyTransactionLimit, BigDecimal monthlyAmountLimit,
                                       Integer yearlyTransactionLimit, BigDecimal yearlyAmountLimit) {
    }

    public record RoutingRequest(String subProductId, String name, Boolean status, Integer retryCount,
                                 Integer retryWaitSeconds, List<RoutingVendorRequest> vendors) {
    }

    public record RoutingVendorDto(String vendorId, String vendorName, int priority, boolean enabled,
                                   boolean vendorActive, BigDecimal minAmount, BigDecimal maxAmount,
                                   Integer dailyTransactionLimit, BigDecimal dailyAmountLimit,
                                   Integer monthlyTransactionLimit, BigDecimal monthlyAmountLimit,
                                   Integer yearlyTransactionLimit, BigDecimal yearlyAmountLimit) {
    }

    public record RoutingDto(Long id, String subProductId, String subProductTitle, String productName, String name,
                             boolean status, int retryCount, int retryWaitSeconds, List<RoutingVendorDto> vendors,
                             long assignedCount, LocalDateTime createdAt, LocalDateTime updatedAt,
                             String updatedBy) {
    }

    // ---- who is assigned ----
    /** type: RT, DT, PT, SD or WL. id: the hierarchy id, for example SCS-RT-001. */
    public record AccountRef(String type, String id) {
    }

    public record AssignmentRequest(List<AccountRef> accounts) {
    }

    public record AccountOption(String type, String id, String name, String status, Long routingId,
                                String routingName) {
    }

    public record AssignmentDto(String type, String id, String name, LocalDateTime assignedAt) {
    }

    // ---- "which vendor would be chosen?" ----
    public record SimulationVendor(String vendorId, String vendorName, int priority, boolean eligible,
                                   String reason) {
    }

    public record SimulationResult(String accountName, Long routingId, String routingName,
                                   List<SimulationVendor> vendors, String chosenVendor, boolean usesDefault,
                                   String defaultVendor, String message) {
    }

    // ---- engine switch and attempts ----
    /** mode: OFF (old Vendor Routing for everyone), PILOT (only the listed accounts), ON (everyone). */
    public record EngineStatus(String mode, List<AssignmentDto> pilotAccounts, String updatedBy,
                               LocalDateTime updatedAt) {
    }

    public record EngineRequest(String mode, List<AccountRef> pilotAccounts) {
    }

    public record AttemptRow(Long id, LocalDateTime at, String transactionRef, String subProductId,
                             String accountType, String accountId, BigDecimal amount, Integer attemptNo,
                             String vendorName, String status, boolean usedDefault, String message) {
    }

    // ---- menu rules ----
    /** mode: OFF, PILOT (only the listed accounts) or ON (everyone). */
    public record MenuRulesStatus(String mode, List<AssignmentDto> accounts, String updatedBy,
                                  LocalDateTime updatedAt) {
    }

    public record MenuRulesRequest(String mode, List<AccountRef> accounts) {
    }

    // ---- coverage (accounts without a routing) and first-time setup ----
    /** For one account type: how many accounts there are and how many have a routing for the sub-product. */
    public record CoverageCount(String type, long total, long withRouting) {
    }

    /** One sub-product: its default vendors (old Vendor Routing master), its routings and who is covered. */
    public record CoverageRow(String subProductId, String subProductTitle, String productName, boolean active,
                              List<String> defaultVendors, long routings, List<CoverageCount> counts) {
    }

    /** subProductIds: the sub-products to set up; accountTypes: RT, DT, PT, SD, WL (empty = all). */
    public record SeedRequest(List<String> subProductIds, List<String> accountTypes) {
    }

    public record SeedResult(boolean dryRun, List<String> lines, int linksCreated, int routingsCreated,
                             int accountsAssigned) {
    }

    // ---- history ----
    public record AuditDto(Long id, Long routingId, String subProductId, String action, String actor,
                           String details, LocalDateTime at) {
    }

    public record PageResult<T>(List<T> rows, long total, int page, int size) {
    }
}
