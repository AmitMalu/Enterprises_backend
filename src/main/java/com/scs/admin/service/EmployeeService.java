package com.scs.admin.service;

import com.scs.admin.dto.employee.EmployeeDtos.*;
import org.springframework.data.domain.Page;

import java.util.List;

/**
 * Employee Management: an employee is an Admin User (AU) with a department, a shift and an employee code.
 * Only SuperAdmin and Admin may call these; an Admin only ever sees and changes their own employees.
 */
public interface EmployeeService {

    EmployeeActionResponse create(CreateEmployeeRequest request);

    Page<EmployeeResponse> list(int page, int size, String search, Long departmentId, String status, Long shiftId);

    EmployeeSummary summary();

    EmployeeResponse get(Long id);

    EmployeeActionResponse update(Long id, UpdateEmployeeRequest request);

    EmployeeResponse changeStatus(Long id, StatusChangeRequest request);

    EmployeeActionResponse resetPassword(Long id);

    EmployeeResponse updatePermissions(Long id, PermissionOverrideRequest request);

    ShiftOverrideResponse addShiftOverride(Long id, ShiftOverrideRequest request);

    List<ShiftOverrideResponse> listShiftOverrides(Long id);

    /** Admin accounts an employee can be created under (SuperAdmin: all, Admin: only themselves). */
    List<AdminOption> adminOptions();
}
