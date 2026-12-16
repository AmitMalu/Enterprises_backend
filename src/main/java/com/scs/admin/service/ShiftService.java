package com.scs.admin.service;

import com.scs.admin.dto.employee.EmployeeDtos.ShiftRequest;
import com.scs.admin.dto.employee.EmployeeDtos.ShiftResponse;

import java.util.List;

public interface ShiftService {

    /** includeInactive (SuperAdmin only) also returns switched-off shifts. */
    List<ShiftResponse> list(boolean includeInactive);

    ShiftResponse create(ShiftRequest request);

    ShiftResponse update(Long id, ShiftRequest request);
}
