package com.scs.admin.controller;

import com.scs.admin.dto.monitoring.MonitoringDtos.*;
import com.scs.admin.response.CommonResponse;
import com.scs.admin.service.monitoring.MonitoringAlertService;
import com.scs.admin.service.monitoring.MonitoringDashboardService;
import com.scs.admin.service.monitoring.MonitoringRuleService;
import com.scs.admin.service.monitoring.TransactionMonitoringScheduler;
import com.scs.admin.service.routing.RoutingActor;
import com.scs.admin.util.JwtUtil;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** Transaction Monitoring (admin pages): dashboard, alerts and rules. Nothing here changes a transaction. */
@Slf4j
@RestController
@RequestMapping("/api/monitoring")
@RequiredArgsConstructor
public class TransactionMonitoringController {

    private final MonitoringDashboardService dashboardService;
    private final MonitoringAlertService alertService;
    private final MonitoringRuleService ruleService;
    private final TransactionMonitoringScheduler scheduler;
    private final JwtUtil jwtUtil;
    private final HttpServletRequest request;

    // ---- dashboard ----
    @GetMapping("/dashboard")
    public ResponseEntity<CommonResponse<Dashboard>> dashboard() {
        return ok(dashboardService::dashboard);
    }

    /** Small call for the header bell. */
    @GetMapping("/open-count")
    public ResponseEntity<CommonResponse<Map<String, Long>>> openCount() {
        return ok(() -> Map.of("open", alertService.countOpen()));
    }

    // ---- alerts ----
    @GetMapping("/alerts")
    public ResponseEntity<CommonResponse<PageResult<AlertDto>>> alerts(
            @RequestParam(required = false) String status, @RequestParam(required = false) String severity,
            @RequestParam(required = false) Long ruleId, @RequestParam(required = false) String accountType,
            @RequestParam(required = false) String accountId, @RequestParam(required = false) String subProductId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ok(() -> alertService.list(status, severity, ruleId, accountType, accountId, subProductId, from, to,
                page, size));
    }

    @PostMapping("/alerts/{id}/acknowledge")
    public ResponseEntity<CommonResponse<AlertDto>> acknowledge(@PathVariable Long id) {
        return ok(() -> alertService.acknowledge(id));
    }

    @PostMapping("/alerts/{id}/resolve")
    public ResponseEntity<CommonResponse<AlertDto>> resolve(@PathVariable Long id,
                                                            @RequestBody(required = false) NotesRequest body) {
        return ok(() -> alertService.resolve(id, body == null ? null : body.notes()));
    }

    @PostMapping("/alerts/{id}/false-positive")
    public ResponseEntity<CommonResponse<AlertDto>> falsePositive(@PathVariable Long id,
                                                                  @RequestBody(required = false) NotesRequest body) {
        return ok(() -> alertService.falsePositive(id, body == null ? null : body.notes()));
    }

    @GetMapping("/alerts/export")
    public ResponseEntity<byte[]> export(
            @RequestParam(required = false) String status, @RequestParam(required = false) String severity,
            @RequestParam(required = false) Long ruleId, @RequestParam(required = false) String accountType,
            @RequestParam(required = false) String accountId, @RequestParam(required = false) String subProductId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        try {
            String csv = alertService.exportCsv(status, severity, ruleId, accountType, accountId, subProductId, from, to);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=transaction-monitoring-alerts.csv")
                    .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                    .body(("﻿" + csv).getBytes(StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage().getBytes(StandardCharsets.UTF_8));
        }
    }

    // ---- rules ----
    @GetMapping("/meta")
    public ResponseEntity<CommonResponse<Meta>> meta() {
        return ok(() -> ruleService.meta(scheduler.isEnabled()));
    }

    @GetMapping("/rules")
    public ResponseEntity<CommonResponse<List<RuleDto>>> rules() {
        return ok(ruleService::list);
    }

    @PostMapping("/rules")
    public ResponseEntity<CommonResponse<RuleDto>> createRule(@RequestBody RuleRequest body) {
        return ok(() -> ruleService.create(body));
    }

    @PutMapping("/rules/{id}")
    public ResponseEntity<CommonResponse<RuleDto>> updateRule(@PathVariable Long id, @RequestBody RuleRequest body) {
        return ok(() -> ruleService.update(id, body));
    }

    @PatchMapping("/rules/{id}/active")
    public ResponseEntity<CommonResponse<RuleDto>> setActive(@PathVariable Long id, @RequestParam boolean value) {
        return ok(() -> ruleService.setActive(id, value));
    }

    @DeleteMapping("/rules/{id}")
    public ResponseEntity<CommonResponse<Void>> deleteRule(@PathVariable Long id) {
        return ok(() -> {
            ruleService.delete(id);
            return null;
        });
    }

    /** The logged-in admin, for "acknowledged by" / "closed by". */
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
            log.debug("[MONITORING] Could not read the user from the token: {}", e.getMessage());
        }
        String fromPage = request.getHeader("X-Admin-User");
        if (fromPage != null && !fromPage.isBlank()) {
            String name = fromPage.trim();
            return name.length() > 150 ? name.substring(0, 150) : name;
        }
        return null;
    }

    private <T> ResponseEntity<CommonResponse<T>> ok(Supplier<T> action) {
        RoutingActor.set(currentUser());
        try {
            return ResponseEntity.ok(new CommonResponse<>(200, "Success", action.get()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(new CommonResponse<>(400, e.getMessage(), null));
        } finally {
            RoutingActor.clear();
        }
    }
}
