package com.scs.admin.service.impl;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EmployeeSessionGuardTest {

    private ShiftPolicyService policy;
    private EmployeeSessionGuard guard;

    @BeforeEach
    void setUp() {
        policy = mock(ShiftPolicyService.class);
        guard = new EmployeeSessionGuard(policy, 60);
    }

    private static ShiftPolicyService.Access allowed(Long endMillis) {
        return new ShiftPolicyService.Access(true, null, endMillis);
    }

    private static ShiftPolicyService.Access denied(String message) {
        return new ShiftPolicyService.Access(false, message, null);
    }

    @Test
    void idsThatAreNotAdminUsersAreNeverLookedUp() {
        assertNull(guard.denialReason("SCS-AD-001"));
        assertNull(guard.denialReason("SCS-SA-001"));
        assertNull(guard.denialReason("ABC-RT-123"));
        assertNull(guard.denialReason(null));
        verifyNoInteractions(policy);
    }

    @Test
    void anAdminTeamMemberWithoutAnEmployeeProfileIsLeftAlone() {
        when(policy.checkAdminUser("AD-AU-001")).thenReturn(Optional.empty());
        assertNull(guard.denialReason("AD-AU-001"));
    }

    @Test
    void aRefusedEmployeeGetsTheMessage() {
        when(policy.checkAdminUser("AD-AU-002")).thenReturn(Optional.of(denied("Login is not allowed outside your shift (Morning 09:00-18:00).")));
        assertEquals("Login is not allowed outside your shift (Morning 09:00-18:00).", guard.denialReason("AD-AU-002"));
    }

    @Test
    void theAnswerIsCachedSoTheDatabaseIsNotAskedForEveryRequest() {
        when(policy.checkAdminUser("AD-AU-003")).thenReturn(Optional.of(allowed(null)));
        for (int i = 0; i < 5; i++) {
            assertNull(guard.denialReason("AD-AU-003"));
        }
        verify(policy, times(1)).checkAdminUser("AD-AU-003");
    }

    @Test
    void invalidateForcesANewLookup() {
        when(policy.checkAdminUser("AD-AU-004")).thenReturn(Optional.of(allowed(null)));
        assertNull(guard.denialReason("AD-AU-004"));

        when(policy.checkAdminUser("AD-AU-004")).thenReturn(Optional.of(denied("Your employee account is inactive. Contact your admin.")));
        assertNull(guard.denialReason("AD-AU-004")); // still the cached "allowed"

        guard.invalidate("AD-AU-004");
        assertEquals("Your employee account is inactive. Contact your admin.", guard.denialReason("AD-AU-004"));
    }

    @Test
    void aCachedAllowedAnswerIsCheckedAgainOnceTheShiftEndHasPassed() {
        long alreadyOver = System.currentTimeMillis() - 1_000;
        when(policy.checkAdminUser("AD-AU-005")).thenReturn(Optional.of(allowed(alreadyOver)));
        assertNull(guard.denialReason("AD-AU-005"));

        when(policy.checkAdminUser("AD-AU-005")).thenReturn(Optional.of(denied("Login is not allowed outside your shift (X).")));
        assertEquals("Login is not allowed outside your shift (X).", guard.denialReason("AD-AU-005"));
    }

    @Test
    void aFailingLookupDoesNotLogEveryoneOut() {
        when(policy.checkAdminUser("AD-AU-006")).thenThrow(new RuntimeException("database down"));
        assertNull(guard.denialReason("AD-AU-006"));
    }
}
