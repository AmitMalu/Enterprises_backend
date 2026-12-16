package com.scs.admin.service.impl;

import com.scs.admin.entities.EmployeeProfile;
import com.scs.admin.entities.EmployeeShiftOverride;
import com.scs.admin.entities.EmployeeStatus;
import com.scs.admin.entities.ShiftMaster;
import com.scs.admin.entities.UserDetails;
import com.scs.admin.repositories.EmployeeProfileRepository;
import com.scs.admin.repositories.EmployeeShiftOverrideRepository;
import com.scs.admin.util.ShiftRules;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Login rules for employees: status, shift, weekly off and one-day overrides.
 *
 * Only Admin Users (hierarchy code AU) that have an employee profile are subject to it. SuperAdmin, Admin and
 * ordinary Admin Team members (AU without a profile) are never limited by shifts.
 */
@Service
@Slf4j
public class ShiftPolicyService {

    /** Result for an employee; sessionEndMillis is when the session has to end (null = no limit). */
    public record Access(boolean allowed, String message, Long sessionEndMillis) {
        static Access allow(Long sessionEndMillis) {
            return new Access(true, null, sessionEndMillis);
        }

        static Access deny(String message) {
            return new Access(false, message, null);
        }
    }

    private final EmployeeProfileRepository profileRepository;
    private final EmployeeShiftOverrideRepository overrideRepository;
    private final Clock clock;
    private final int graceMinutes;

    @Autowired
    public ShiftPolicyService(EmployeeProfileRepository profileRepository,
                              EmployeeShiftOverrideRepository overrideRepository,
                              @Value("${employee.shift.timezone:Asia/Kolkata}") String timezone,
                              @Value("${employee.shift.grace-minutes:15}") int graceMinutes) {
        this(profileRepository, overrideRepository, Clock.system(ZoneId.of(timezone)), graceMinutes);
    }

    ShiftPolicyService(EmployeeProfileRepository profileRepository,
                       EmployeeShiftOverrideRepository overrideRepository,
                       Clock clock,
                       int graceMinutes) {
        this.profileRepository = profileRepository;
        this.overrideRepository = overrideRepository;
        this.clock = clock;
        this.graceMinutes = graceMinutes;
    }

    /** Empty when the user is not an employee (nothing to restrict). */
    public Optional<Access> checkUser(UserDetails user) {
        if (user == null || user.getHierarchyCode() == null || !"AU".equalsIgnoreCase(user.getHierarchyCode())) {
            return Optional.empty();
        }
        return checkAdminUser(user.getHierarchyId());
    }

    public Optional<Access> checkAdminUser(String adminUserId) {
        if (adminUserId == null || adminUserId.isBlank()) {
            return Optional.empty();
        }
        return profileRepository.findByAdminUserId(adminUserId).map(this::evaluate);
    }

    private Access evaluate(EmployeeProfile profile) {
        if (profile.getStatus() != EmployeeStatus.ACTIVE) {
            return Access.deny("Your employee account is " + profile.getStatus().name().toLowerCase(Locale.ROOT)
                    + ". Contact your admin.");
        }

        ShiftMaster shift = profile.getShift();
        LocalDateTime now = LocalDateTime.now(clock);

        List<ShiftRules.DayOverride> overrides = overrideRepository
                .findByEmployeeIdAndOverrideDate(profile.getId(), now.toLocalDate())
                .stream()
                .map(this::toRule)
                .toList();

        ShiftRules.ShiftSpec spec = new ShiftRules.ShiftSpec(
                ShiftRules.label(shift.getName(), shift.isAlwaysOpen(), shift.getStartTime(), shift.getEndTime()),
                shift.isAlwaysOpen(), shift.getStartTime(), shift.getEndTime());

        ShiftRules.Decision decision = ShiftRules.evaluate(
                spec, ShiftRules.parseWeeklyOff(profile.getWeeklyOff()), overrides, now, graceMinutes);

        if (!decision.allowed()) {
            return Access.deny(decision.reason());
        }
        Long endMillis = decision.windowEnd() == null
                ? null
                : decision.windowEnd().atZone(clock.getZone()).toInstant().toEpochMilli();
        return Access.allow(endMillis);
    }

    private ShiftRules.DayOverride toRule(EmployeeShiftOverride o) {
        return new ShiftRules.DayOverride(o.getAllowedFrom(), o.getAllowedTo());
    }

    /**
     * The expiry of a new session token: one hour, but never later than the end of the employee's shift
     * (plus grace). {@code oneHourFromNow} is passed in so the caller keeps one source for "now".
     */
    public long capTokenExpiry(UserDetails user, long oneHourFromNowMillis) {
        try {
            Optional<Access> access = checkUser(user);
            if (access.isPresent() && access.get().allowed() && access.get().sessionEndMillis() != null) {
                return Math.min(oneHourFromNowMillis, access.get().sessionEndMillis());
            }
        } catch (Exception e) {
            // the shift was already checked at login; a failure here must not break the login itself
            log.error("Could not cap the token expiry for {}: {}", user == null ? null : user.getHierarchyId(), e.getMessage());
        }
        return oneHourFromNowMillis;
    }
}
