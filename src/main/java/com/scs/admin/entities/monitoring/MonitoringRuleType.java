package com.scs.admin.entities.monitoring;

/**
 * AMOUNT_THRESHOLD - one transaction of minAmount or more
 * VELOCITY         - more than maxCount transactions by one account within windowMinutes
 * FAILURE_RATE     - more than maxCount failed transactions by one account within windowMinutes
 * STUCK_PENDING    - a transaction still pending after stuckMinutes
 * REPEATED_AMOUNT  - maxCount or more transactions of the exact same amount by one account today (information)
 * DAILY_VOLUME     - one account's transactions today (not failed) total more than maxAmount
 */
public enum MonitoringRuleType {
    AMOUNT_THRESHOLD,
    VELOCITY,
    FAILURE_RATE,
    STUCK_PENDING,
    REPEATED_AMOUNT,
    DAILY_VOLUME
}
