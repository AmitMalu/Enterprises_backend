package com.scs.admin.service.impl;

import com.scs.admin.entities.*;
import com.scs.admin.repositories.EmployeeProfileRepository;
import com.scs.admin.repositories.EmployeeShiftOverrideRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ShiftPolicyServiceTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private EmployeeProfileRepository profiles;
    private EmployeeShiftOverrideRepository overrides;

    @BeforeEach
    void setUp() {
        profiles = mock(EmployeeProfileRepository.class);
        overrides = mock(EmployeeShiftOverrideRepository.class);
        when(overrides.findByEmployeeIdAndOverrideDate(any(), any())).thenReturn(List.of());
    }

    /** 2026-12-14 is a Monday. */
    private ShiftPolicyService serviceAt(int day, int hour, int minute) {
        Clock clock = Clock.fixed(LocalDateTime.of(2026, 12, day, hour, minute).atZone(IST).toInstant(), IST);
        return new ShiftPolicyService(profiles, overrides, clock, 15);
    }

    private EmployeeProfile employee(EmployeeStatus status) {
        ShiftMaster shift = new ShiftMaster();
        shift.setName("Morning");
        shift.setStartTime(LocalTime.of(9, 0));
        shift.setEndTime(LocalTime.of(18, 0));

        EmployeeProfile p = new EmployeeProfile();
        p.setId(7L);
        p.setAdminUserId("AD-AU-001");
        p.setShift(shift);
        p.setStatus(status);
        p.setWeeklyOff("SUNDAY");
        when(profiles.findByAdminUserId("AD-AU-001")).thenReturn(Optional.of(p));
        return p;
    }

    private static UserDetails adminUser(String hierarchyId, String code) {
        UserDetails u = new UserDetails();
        u.setHierarchyId(hierarchyId);
        u.setHierarchyCode(code);
        return u;
    }

    @Test
    void anAdminUserWithoutAProfileIsNotRestricted() {
        when(profiles.findByAdminUserId("AD-AU-009")).thenReturn(Optional.empty());
        assertTrue(serviceAt(14, 23, 0).checkUser(adminUser("AD-AU-009", "AU")).isEmpty());
    }

    @Test
    void usersThatAreNotAdminUsersAreNeverChecked() {
        assertTrue(serviceAt(14, 23, 0).checkUser(adminUser("SCS-AD-001", "AD")).isEmpty());
        assertTrue(serviceAt(14, 23, 0).checkUser(adminUser("SCS-SA-001", "SA")).isEmpty());
        verifyNoInteractions(profiles);
    }

    @Test
    void anActiveEmployeeInsideTheShiftIsAllowedUntilTheShiftEndPlusGrace() {
        employee(EmployeeStatus.ACTIVE);
        ShiftPolicyService.Access access = serviceAt(14, 10, 0).checkUser(adminUser("AD-AU-001", "AU")).orElseThrow();
        assertTrue(access.allowed());
        long expected = LocalDateTime.of(2026, 12, 14, 18, 15).atZone(IST).toInstant().toEpochMilli();
        assertEquals(expected, access.sessionEndMillis());
    }

    @Test
    void outsideTheShiftIsRefused() {
        employee(EmployeeStatus.ACTIVE);
        ShiftPolicyService.Access access = serviceAt(14, 20, 0).checkUser(adminUser("AD-AU-001", "AU")).orElseThrow();
        assertFalse(access.allowed());
        assertTrue(access.message().contains("outside your shift"));
    }

    @Test
    void anInactiveOrSuspendedEmployeeIsRefusedEvenInsideTheShift() {
        employee(EmployeeStatus.INACTIVE);
        ShiftPolicyService.Access inactive = serviceAt(14, 10, 0).checkUser(adminUser("AD-AU-001", "AU")).orElseThrow();
        assertFalse(inactive.allowed());
        assertTrue(inactive.message().contains("inactive"));

        employee(EmployeeStatus.SUSPENDED);
        assertFalse(serviceAt(14, 10, 0).checkUser(adminUser("AD-AU-001", "AU")).orElseThrow().allowed());
    }

    @Test
    void aWholeDayOverrideAllowsLoginOnTheWeeklyOff() {
        employee(EmployeeStatus.ACTIVE);
        EmployeeShiftOverride o = new EmployeeShiftOverride();
        o.setEmployeeId(7L);
        o.setOverrideDate(LocalDate.of(2026, 12, 13)); // Sunday
        when(overrides.findByEmployeeIdAndOverrideDate(eq(7L), eq(LocalDate.of(2026, 12, 13)))).thenReturn(List.of(o));

        ShiftPolicyService.Access access = serviceAt(13, 11, 0).checkUser(adminUser("AD-AU-001", "AU")).orElseThrow();
        assertTrue(access.allowed());
        assertNull(access.message());
    }

    @Test
    void theTokenNeverOutlivesTheShift() {
        employee(EmployeeStatus.ACTIVE);
        long now = LocalDateTime.of(2026, 12, 14, 17, 40).atZone(IST).toInstant().toEpochMilli();
        long oneHour = now + 3_600_000L;
        long shiftEnd = LocalDateTime.of(2026, 12, 14, 18, 15).atZone(IST).toInstant().toEpochMilli();

        assertEquals(shiftEnd, serviceAt(14, 17, 40).capTokenExpiry(adminUser("AD-AU-001", "AU"), oneHour));
    }

    @Test
    void theTokenKeepsItsOneHourWhenTheShiftEndsLaterOrThereIsNoShift() {
        employee(EmployeeStatus.ACTIVE);
        long now = LocalDateTime.of(2026, 12, 14, 10, 0).atZone(IST).toInstant().toEpochMilli();
        long oneHour = now + 3_600_000L;
        assertEquals(oneHour, serviceAt(14, 10, 0).capTokenExpiry(adminUser("AD-AU-001", "AU"), oneHour));

        // not an employee, and not an AU at all
        assertEquals(oneHour, serviceAt(14, 10, 0).capTokenExpiry(adminUser("SCS-AD-001", "AD"), oneHour));
    }

    @Test
    void aFailureWhileCappingNeverBreaksTheLogin() {
        when(profiles.findByAdminUserId(any())).thenThrow(new RuntimeException("database down"));
        assertEquals(12345L, serviceAt(14, 10, 0).capTokenExpiry(adminUser("AD-AU-001", "AU"), 12345L));
    }
}
