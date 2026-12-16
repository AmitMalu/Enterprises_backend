package com.scs.admin.service.impl;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Called for every authenticated request (from AESFilter) to stop an employee's session when their shift has ended
 * or the account was deactivated. The answer is cached for a short time so most requests cost no database lookup,
 * and the cache is cleared at once when an admin changes the employee.
 *
 * Only ids of the form XXX-AU-nnn are looked at; everything else returns immediately.
 */
@Component
@Slf4j
public class EmployeeSessionGuard {

    private record Cached(Optional<ShiftPolicyService.Access> access, long checkedAtMillis) {
    }

    private final ShiftPolicyService shiftPolicyService;
    private final ConcurrentHashMap<String, Cached> cache = new ConcurrentHashMap<>();
    private final long ttlMillis;

    @Autowired
    public EmployeeSessionGuard(ShiftPolicyService shiftPolicyService,
                                @Value("${employee.session.cache-seconds:60}") int cacheSeconds) {
        this.shiftPolicyService = shiftPolicyService;
        this.ttlMillis = Math.max(0, cacheSeconds) * 1000L;
    }

    /** The message to send back (HTTP 401) when the session must end, or null when the request may go on. */
    public String denialReason(String hierarchyId) {
        if (!isAdminUserId(hierarchyId)) {
            return null;
        }
        try {
            long now = System.currentTimeMillis();
            Cached cached = cache.get(hierarchyId);
            if (cached == null || isStale(cached, now)) {
                cached = new Cached(shiftPolicyService.checkAdminUser(hierarchyId), now);
                cache.put(hierarchyId, cached);
            }
            return cached.access().filter(a -> !a.allowed()).map(ShiftPolicyService.Access::message).orElse(null);
        } catch (Exception e) {
            // A failing lookup must not log every employee out; the login itself already applied the rules.
            log.error("Employee session check failed for {}: {}", hierarchyId, e.getMessage());
            return null;
        }
    }

    /** Forget what we know about this employee (after a status, shift or override change). */
    public void invalidate(String adminUserId) {
        if (adminUserId != null) {
            cache.remove(adminUserId);
        }
    }

    private boolean isStale(Cached cached, long now) {
        if (now - cached.checkedAtMillis() >= ttlMillis) {
            return true;
        }
        // allowed until a known moment: re-check once that moment has passed
        return cached.access()
                .filter(ShiftPolicyService.Access::allowed)
                .map(ShiftPolicyService.Access::sessionEndMillis)
                .map(end -> now > end)
                .orElse(false);
    }

    static boolean isAdminUserId(String hierarchyId) {
        if (hierarchyId == null) {
            return false;
        }
        String[] parts = hierarchyId.split("-");
        return parts.length >= 3 && "AU".equals(parts[1]);
    }
}
