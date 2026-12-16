package com.scs.admin.service.impl;

import com.scs.admin.exception.EmployeeApiException;
import com.scs.admin.util.TokenPayload;
import com.scs.admin.util.TokenUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.junit.jupiter.api.Assertions.*;

class EmployeeCallerResolverTest {

    private final EmployeeCallerResolver resolver = new EmployeeCallerResolver(new TokenUtil());

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    private void request(String hierarchyId, Boolean bound) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (hierarchyId != null) {
            request.addHeader("Authorization", "Bearer " + hierarchyId + "|salt|iv|cipher");
        }
        if (bound != null) {
            request.setAttribute(TokenPayload.BOUND_REQUEST_ATTRIBUTE, bound);
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @Test
    void aSuperAdminSeesEverythingSoThereIsNoScope() {
        request("SCS-SA-001", true);
        EmployeeCallerResolver.Caller caller = resolver.requireAdminOrSuperAdmin();
        assertTrue(caller.superAdmin());
        assertNull(caller.parentScope());
    }

    @Test
    void anAdminIsScopedToTheirOwnAccount() {
        request("SCS-AD-002", true);
        EmployeeCallerResolver.Caller caller = resolver.requireAdminOrSuperAdmin();
        assertFalse(caller.superAdmin());
        assertEquals("SCS-AD-002", caller.parentScope());
    }

    @Test
    void everyoneElseIsRefused() {
        for (String id : new String[]{"AD-AU-001", "ABC-RT-123", "ABC-DT-1", "WL-WLAU-001"}) {
            request(id, true);
            EmployeeApiException e = assertThrows(EmployeeApiException.class, resolver::requireAdminOrSuperAdmin, id);
            assertEquals(HttpStatus.FORBIDDEN, e.getStatus(), id);
        }
    }

    @Test
    void aTokenThatWasNotConfirmedByTheFilterIsRefused() {
        request("SCS-SA-001", false);   // legacy token
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(EmployeeApiException.class, resolver::requireAdminOrSuperAdmin).getStatus());

        request("SCS-SA-001", null);    // filter did not run
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(EmployeeApiException.class, resolver::requireAdminOrSuperAdmin).getStatus());
    }

    @Test
    void aMissingOrBrokenTokenIsRefused() {
        request(null, true);
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(EmployeeApiException.class, resolver::requireAdminOrSuperAdmin).getStatus());

        RequestContextHolder.resetRequestAttributes();
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(EmployeeApiException.class, resolver::requireAdminOrSuperAdmin).getStatus());
    }

    @Test
    void onlyTheSuperAdminPassesTheSuperAdminCheck() {
        request("SCS-SA-001", true);
        assertTrue(resolver.requireSuperAdmin().superAdmin());

        request("SCS-AD-001", true);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(EmployeeApiException.class, resolver::requireSuperAdmin).getStatus());
    }
}
