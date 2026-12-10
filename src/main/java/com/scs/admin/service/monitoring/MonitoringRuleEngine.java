package com.scs.admin.service.monitoring;

import com.scs.admin.entities.SubProducts;
import com.scs.admin.entities.monitoring.MonitoringRule;
import com.scs.admin.entities.monitoring.MonitoringRuleType;
import com.scs.admin.entities.monitoring.MonitoringTxn;
import com.scs.admin.service.monitoring.MonitoringAlertService.NewAlert;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Checks the monitoring rules against monitoring_transactions (monitoring's own table, never the transaction
 * tables) and raises alerts. Each rule is checked on its own: a problem with one rule is logged and the others
 * still run.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MonitoringRuleEngine {

    /** Stuck transactions older than this are not alerted any more. */
    static final int STUCK_LOOKBACK_DAYS = 3;
    static final int MAX_ROWS = 500;

    private final MonitoringAlertService alerts;

    @PersistenceContext
    private EntityManager em;

    /** Instant rules on newly seen transactions (amount threshold). */
    public int onNew(List<MonitoringTxn> fresh, List<MonitoringRule> rules, Map<String, SubProducts> subProducts) {
        int raised = 0;
        for (MonitoringRule rule : rules) {
            if (rule.getRuleType() != MonitoringRuleType.AMOUNT_THRESHOLD || rule.getMinAmount() == null) {
                continue;
            }
            try {
                Scope scope = Scope.of(rule);
                for (MonitoringTxn t : fresh) {
                    if (t.getAmount() == null || t.getAmount().compareTo(rule.getMinAmount()) < 0 || !scope.matches(t)) {
                        continue;
                    }
                    if (alerts.raise(new NewAlert(rule, t.getAccountType(), t.getAccountId(), t.getSubProductId(),
                            title(t, subProducts), t.getTransactionRef(), t.getId(), t.getAmount(),
                            label(t, subProducts) + " of " + rupees(t.getAmount()) + " (" + t.getDirection() + ", "
                                    + t.getStatus().toLowerCase(Locale.ROOT) + ") is at or above "
                                    + rupees(rule.getMinAmount()),
                            "R" + rule.getId() + "|T" + t.getId()))) {
                        raised++;
                    }
                }
            } catch (Exception e) {
                log.error("[MONITORING] Rule {} failed: {}", rule.getId(), e.getMessage());
            }
        }
        return raised;
    }

    /** Window rules, run every sweep. */
    @Transactional(readOnly = true)
    public int sweep(List<MonitoringRule> rules, Map<String, SubProducts> subProducts) {
        int raised = 0;
        for (MonitoringRule rule : rules) {
            try {
                raised += switch (rule.getRuleType()) {
                    case VELOCITY -> velocity(rule, false, subProducts);
                    case FAILURE_RATE -> velocity(rule, true, subProducts);
                    case STUCK_PENDING -> stuck(rule, subProducts);
                    case REPEATED_AMOUNT -> repeatedAmount(rule);
                    case DAILY_VOLUME -> dailyVolume(rule);
                    case AMOUNT_THRESHOLD -> 0;
                };
            } catch (Exception e) {
                log.error("[MONITORING] Rule {} ({}) failed: {}", rule.getId(), rule.getRuleType(), e.getMessage());
            }
        }
        return raised;
    }

    /** More than maxCount transactions (or failed ones) by one account within windowMinutes. */
    private int velocity(MonitoringRule rule, boolean failedOnly, Map<String, SubProducts> subProducts) {
        if (rule.getWindowMinutes() == null || rule.getMaxCount() == null) {
            return 0;
        }
        LocalDateTime since = LocalDateTime.now().minusMinutes(rule.getWindowMinutes());
        Scope scope = Scope.of(rule);
        TypedQuery<Object[]> q = em.createQuery("SELECT t.accountType, t.accountId, COUNT(t), SUM(t.amount) "
                + "FROM MonitoringTxn t WHERE t.occurredAt >= :since" + (failedOnly ? " AND t.status = 'FAILED'" : "")
                + scope.jpql() + " GROUP BY t.accountType, t.accountId HAVING COUNT(t) > :max", Object[].class);
        q.setParameter("since", since).setParameter("max", (long) rule.getMaxCount());
        scope.bind(q);
        int raised = 0;
        for (Object[] r : q.setMaxResults(MAX_ROWS).getResultList()) {
            String type = (String) r[0];
            String acct = (String) r[1];
            // One alert per account per window.
            if (alerts.raisedSince(rule.getId(), type, acct, since)) {
                continue;
            }
            long count = (Long) r[2];
            BigDecimal sum = r[3] == null ? BigDecimal.ZERO : (BigDecimal) r[3];
            String what = failedOnly ? "failed transactions" : "transactions";
            if (alerts.raise(new NewAlert(rule, type, acct, null, scope.label(subProducts), null, null, sum,
                    count + " " + what + " (" + rupees(sum) + ") in the last " + rule.getWindowMinutes()
                            + " minutes, more than the limit of " + rule.getMaxCount(), null))) {
                raised++;
            }
        }
        return raised;
    }

    /** Transactions still pending after stuckMinutes. */
    private int stuck(MonitoringRule rule, Map<String, SubProducts> subProducts) {
        if (rule.getStuckMinutes() == null) {
            return 0;
        }
        LocalDateTime now = LocalDateTime.now();
        Scope scope = Scope.of(rule);
        TypedQuery<MonitoringTxn> q = em.createQuery("SELECT t FROM MonitoringTxn t WHERE t.status = 'PENDING' "
                + "AND t.occurredAt <= :cut AND t.occurredAt >= :floor" + scope.jpql() + " ORDER BY t.occurredAt",
                MonitoringTxn.class);
        q.setParameter("cut", now.minusMinutes(rule.getStuckMinutes()))
                .setParameter("floor", now.minusDays(STUCK_LOOKBACK_DAYS));
        scope.bind(q);
        int raised = 0;
        for (MonitoringTxn t : q.setMaxResults(MAX_ROWS).getResultList()) {
            long minutes = java.time.Duration.between(t.getOccurredAt(), now).toMinutes();
            if (alerts.raise(new NewAlert(rule, t.getAccountType(), t.getAccountId(), t.getSubProductId(),
                    title(t, subProducts), t.getTransactionRef(), t.getId(), t.getAmount(),
                    label(t, subProducts) + " of " + rupees(t.getAmount()) + " still pending after " + minutes
                            + " minutes (limit " + rule.getStuckMinutes() + ")",
                    "R" + rule.getId() + "|T" + t.getId()))) {
                raised++;
            }
        }
        return raised;
    }

    /** maxCount or more transactions of exactly the same amount by one account today. */
    private int repeatedAmount(MonitoringRule rule) {
        if (rule.getMaxCount() == null) {
            return 0;
        }
        LocalDate today = LocalDate.now();
        Scope scope = Scope.of(rule);
        TypedQuery<Object[]> q = em.createQuery("SELECT t.accountType, t.accountId, t.amount, COUNT(t) "
                + "FROM MonitoringTxn t WHERE t.occurredAt >= :since AND t.amount > 0" + scope.jpql()
                + " GROUP BY t.accountType, t.accountId, t.amount HAVING COUNT(t) >= :min", Object[].class);
        q.setParameter("since", today.atStartOfDay()).setParameter("min", (long) rule.getMaxCount());
        scope.bind(q);
        int raised = 0;
        for (Object[] r : q.setMaxResults(MAX_ROWS).getResultList()) {
            BigDecimal amount = (BigDecimal) r[2];
            if (alerts.raise(new NewAlert(rule, (String) r[0], (String) r[1], null, null, null, null, amount,
                    r[3] + " transactions of exactly " + rupees(amount) + " today (" + rule.getMaxCount()
                            + " or more). Match them by transaction id, not by amount.",
                    "R" + rule.getId() + "|" + r[0] + "|" + r[1] + "|" + amount.stripTrailingZeros().toPlainString()
                            + "|" + today))) {
                raised++;
            }
        }
        return raised;
    }

    /** One account's transactions today (not failed) above maxAmount. */
    private int dailyVolume(MonitoringRule rule) {
        if (rule.getMaxAmount() == null) {
            return 0;
        }
        LocalDate today = LocalDate.now();
        Scope scope = Scope.of(rule);
        TypedQuery<Object[]> q = em.createQuery("SELECT t.accountType, t.accountId, SUM(t.amount), COUNT(t) "
                + "FROM MonitoringTxn t WHERE t.occurredAt >= :since AND t.status <> 'FAILED'" + scope.jpql()
                + " GROUP BY t.accountType, t.accountId HAVING SUM(t.amount) > :max", Object[].class);
        q.setParameter("since", today.atStartOfDay()).setParameter("max", rule.getMaxAmount());
        scope.bind(q);
        int raised = 0;
        for (Object[] r : q.setMaxResults(MAX_ROWS).getResultList()) {
            BigDecimal sum = (BigDecimal) r[2];
            if (alerts.raise(new NewAlert(rule, (String) r[0], (String) r[1], null, null, null, null, sum,
                    "Transactions today total " + rupees(sum) + " in " + r[3] + " transactions, above the daily "
                            + "limit of " + rupees(rule.getMaxAmount()),
                    "R" + rule.getId() + "|" + r[0] + "|" + r[1] + "|" + today))) {
                raised++;
            }
        }
        return raised;
    }

    // ---- scope: which sub-products and account types a rule covers ----

    record Scope(Set<String> subProducts, Set<String> accountTypes) {

        static Scope of(MonitoringRule r) {
            return new Scope(MonitoringRuleService.csvSet(r.getSubProducts()),
                    MonitoringRuleService.csvSet(r.getAccountTypes()));
        }

        boolean matches(MonitoringTxn t) {
            return (subProducts.isEmpty() || subProducts.contains(t.getSubProductId()))
                    && (accountTypes.isEmpty() || accountTypes.contains(t.getAccountType()));
        }

        String jpql() {
            return (subProducts.isEmpty() ? "" : " AND t.subProductId IN :sps")
                    + (accountTypes.isEmpty() ? "" : " AND t.accountType IN :types");
        }

        void bind(TypedQuery<?> q) {
            if (!subProducts.isEmpty()) {
                q.setParameter("sps", subProducts);
            }
            if (!accountTypes.isEmpty()) {
                q.setParameter("types", accountTypes);
            }
        }

        /** The sub-product title when the rule covers exactly one. */
        String label(Map<String, SubProducts> index) {
            if (subProducts.size() != 1) {
                return null;
            }
            SubProducts sp = index.get(subProducts.iterator().next().toLowerCase(Locale.ROOT));
            return sp == null ? null : sp.getSubProductTitle();
        }
    }

    private static String title(MonitoringTxn t, Map<String, SubProducts> index) {
        if (t.getSubProductId() != null) {
            SubProducts sp = index.get(t.getSubProductId().toLowerCase(Locale.ROOT));
            if (sp != null) {
                return sp.getSubProductTitle();
            }
        }
        return t.getSubProductName();
    }

    private static String label(MonitoringTxn t, Map<String, SubProducts> index) {
        String title = title(t, index);
        return (title == null || title.isBlank() ? "Transaction" : title) + " "
                + (t.getTransactionRef() == null ? "" : t.getTransactionRef());
    }

    static String rupees(BigDecimal v) {
        if (v == null) {
            return "₹0";
        }
        // Indian grouping: ₹5,00,000.50
        BigDecimal abs = v.abs().setScale(2, java.math.RoundingMode.HALF_UP);
        String whole = abs.toBigInteger().toString();
        String paise = abs.remainder(BigDecimal.ONE).movePointRight(2).toBigInteger().toString();
        StringBuilder sb = new StringBuilder();
        int n = whole.length();
        for (int i = 0; i < n; i++) {
            sb.append(whole.charAt(i));
            int left = n - i - 1;
            if (left > 0 && (left == 3 || (left > 3 && (left - 3) % 2 == 0))) {
                sb.append(',');
            }
        }
        String out = "₹" + (v.signum() < 0 ? "-" : "") + sb;
        return "0".equals(paise) ? out : out + "." + (paise.length() == 1 ? "0" + paise : paise);
    }
}
