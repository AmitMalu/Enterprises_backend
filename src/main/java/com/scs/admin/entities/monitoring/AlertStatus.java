package com.scs.admin.entities.monitoring;

/** AUTO_RESOLVED: closed by the system (a stuck transaction later got a final status), not by a person. */
public enum AlertStatus {
    OPEN,
    ACKNOWLEDGED,
    RESOLVED,
    FALSE_POSITIVE,
    AUTO_RESOLVED
}
