package com.scs.admin.controller;

import com.scs.admin.dto.employee.EmployeeDtos.DepartmentRequest;
import com.scs.admin.dto.employee.EmployeeDtos.DepartmentResponse;
import com.scs.admin.response.CommonResponse;
import com.scs.admin.service.DepartmentService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Departments. Anyone signed in can read the list for a dropdown (scope=EMPLOYEE, CHARGEBACK or INVOICE);
 * creating, changing and listing switched-off departments is SuperAdmin only.
 */
@RestController
@RequestMapping("/api/departments")
@RequiredArgsConstructor
public class DepartmentController {

    private final DepartmentService departmentService;

    @GetMapping
    public ResponseEntity<CommonResponse<List<DepartmentResponse>>> list(
            @RequestParam(required = false) String scope,
            @RequestParam(defaultValue = "false") boolean includeInactive) {
        return ResponseEntity.ok(CommonResponse.success(
                departmentService.list(scope, includeInactive), "Departments fetched successfully"));
    }

    @PostMapping
    public ResponseEntity<CommonResponse<DepartmentResponse>> create(@RequestBody DepartmentRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(CommonResponse.created(departmentService.create(request), "Department created successfully"));
    }

    @PutMapping("/{id}")
    public ResponseEntity<CommonResponse<DepartmentResponse>> update(@PathVariable Long id,
                                                                     @RequestBody DepartmentRequest request) {
        return ResponseEntity.ok(CommonResponse.success(departmentService.update(id, request), "Department updated successfully"));
    }
}
