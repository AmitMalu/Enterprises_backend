package com.scs.admin.service;

import com.scs.admin.dto.employee.EmployeeDtos.DepartmentRequest;
import com.scs.admin.dto.employee.EmployeeDtos.DepartmentResponse;

import java.util.List;

public interface DepartmentService {

    /**
     * Departments for a dropdown. scope (EMPLOYEE, CHARGEBACK, INVOICE) limits the list to departments with that
     * tag; includeInactive (SuperAdmin only) also returns switched-off ones.
     */
    List<DepartmentResponse> list(String scope, boolean includeInactive);

    DepartmentResponse create(DepartmentRequest request);

    DepartmentResponse update(Long id, DepartmentRequest request);
}
