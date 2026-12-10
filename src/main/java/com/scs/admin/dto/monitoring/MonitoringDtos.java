package com.scs.admin.dto.monitoring;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** Request and response shapes for Transaction Monitoring (admin pages). */
public final class MonitoringDtos {

    private MonitoringDtos() {
    }

    // ---- rules ----
    public record RuleRequest(String name, String description, String ruleType, String severity, Boolean active,
                              List<String> subProducts, List<String> accountTypes, BigDecimal minAmount,
                              BigDecimal maxAmount, Integer windowMinutes, Integer maxCount, Integer stuckMinutes) {
    }

    public record RuleDto(Long id, String name, String description, String ruleType, String severity, boolean active,
                          List<String> subProducts, List<String> accountTypes, BigDecimal minAmount,
                          BigDecimal maxAmount, Integer windowMinutes, Integer maxCount, Integer stuckMinutes,
                          String summary, LocalDateTime updatedAt, String updatedBy) {
    }

    /** What a rule type means and which fields it uses, for the rule form. */
    public record RuleTypeInfo(String type, String label, String help, List<String> fields) {
    }

    public record Option(String value, String label) {
    }

    public record Meta(List<RuleTypeInfo> ruleTypes, List<String> severities, List<Option> subProducts,
                       List<Option> accountTypes, boolean enabled) {
    }

    // ---- alerts ----
    public record AlertDto(Long id, Long ruleId, String ruleName, String ruleType, String severity, String status,
                           String accountType, String accountId, String accountName, String subProductId,
                           String subProductTitle, String transactionRef, BigDecimal amount, String message,
                           String acknowledgedBy, LocalDateTime acknowledgedAt, String resolvedBy,
                           LocalDateTime resolvedAt, String resolutionNotes, LocalDateTime createdAt) {
    }

    public record NotesRequest(String notes) {
    }

    public record PageResult<T>(List<T> rows, long total, int page, int size) {
    }

    // ---- dashboard ----
    public record ProductLine(String subProductId, String title, long total, long success, long failed, long pending,
                              BigDecimal amount) {
    }

    public record AccountLine(String accountType, String accountId, String accountName, long openAlerts) {
    }

    public record ScanLine(String sourceTable, long lastId, LocalDateTime lastRunAt, String lastError, long rowsAdded) {
    }

    public record Dashboard(boolean enabled, long openTotal, Map<String, Long> openBySeverity, long activeRules,
                            long last24hTotal, long last24hFailed, long last24hPending, BigDecimal last24hAmount,
                            List<ProductLine> last24hByProduct, List<AccountLine> topAccounts,
                            List<AlertDto> recentAlerts, List<ScanLine> scanner, LocalDateTime lastSweepAt) {
    }
}
