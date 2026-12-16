package com.scs.admin.service.impl;

import com.scs.admin.exception.EmployeeApiException;
import com.scs.admin.util.TokenPayload;
import com.scs.admin.util.TokenUtil;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Works out who is calling an Employee Management API and whether they may.
 *
 * Only SuperAdmin (SA) and Admin (AD) can manage employees. The caller is taken from the hierarchy id in the token
 * and only trusted when AESFilter confirmed it against the encrypted part of the token; a token issued before
 * that check existed is refused, so the caller has to log in again once.
 */
@Component
public class EmployeeCallerResolver {

    /** parentScope is null for SuperAdmin (sees every employee) and the Admin's own id for an Admin. */
    public record Caller(String hierarchyId, boolean superAdmin) {
        public String parentScope() {
            return superAdmin ? null : hierarchyId;
        }
    }

    private final TokenUtil tokenUtil;

    @Autowired
    public EmployeeCallerResolver(TokenUtil tokenUtil) {
        this.tokenUtil = tokenUtil;
    }

    public Caller requireAdminOrSuperAdmin() {
        Caller caller = resolve();
        return caller;
    }

    public Caller requireSuperAdmin() {
        Caller caller = resolve();
        if (!caller.superAdmin()) {
            throw EmployeeApiException.forbidden("Only the SuperAdmin can do this.");
        }
        return caller;
    }

    private Caller resolve() {
        HttpServletRequest request = currentRequest();
        if (request == null || !Boolean.TRUE.equals(request.getAttribute(TokenPayload.BOUND_REQUEST_ATTRIBUTE))) {
            throw EmployeeApiException.unauthorized("Your session is outdated. Please log in again.");
        }

        String hierarchyId;
        try {
            hierarchyId = tokenUtil.extractHierarchyId();
        } catch (RuntimeException e) {
            throw EmployeeApiException.unauthorized("Invalid token.");
        }

        String role = roleOf(hierarchyId);
        if (!"SA".equals(role) && !"AD".equals(role)) {
            throw EmployeeApiException.forbidden("Only the SuperAdmin or an Admin can manage employees.");
        }
        return new Caller(hierarchyId, "SA".equals(role));
    }

    /** SCS-AD-001 -> AD. */
    static String roleOf(String hierarchyId) {
        if (hierarchyId == null) {
            return "";
        }
        String[] parts = hierarchyId.trim().split("-");
        return parts.length >= 2 ? parts[1].trim().toUpperCase() : "";
    }

    private HttpServletRequest currentRequest() {
        var attributes = RequestContextHolder.getRequestAttributes();
        return attributes instanceof ServletRequestAttributes sra ? sra.getRequest() : null;
    }
}
