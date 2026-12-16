package com.scs.admin.controller;

import com.scs.admin.dto.employee.EmployeeDtos.*;
import com.scs.admin.response.CommonResponse;
import com.scs.admin.service.EmployeeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Employee Management. SuperAdmin and Admin only (checked in the service); an Admin only ever sees their own
 * employees. Errors are turned into the right HTTP status by EmployeeExceptionHandler.
 */
@Slf4j
@RestController
@RequestMapping("/api/employees")
@RequiredArgsConstructor
public class EmployeeController {

    private final EmployeeService employeeService;

    @PostMapping
    public ResponseEntity<CommonResponse<EmployeeActionResponse>> create(@RequestBody CreateEmployeeRequest request) {
        EmployeeActionResponse created = employeeService.create(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(CommonResponse.created(created, "Employee created successfully"));
    }

    @GetMapping
    public ResponseEntity<CommonResponse<Page<EmployeeResponse>>> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) Long departmentId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long shiftId) {
        return ResponseEntity.ok(CommonResponse.success(
                employeeService.list(page, size, search, departmentId, status, shiftId), "Employees fetched successfully"));
    }

    @GetMapping("/summary")
    public ResponseEntity<CommonResponse<EmployeeSummary>> summary() {
        return ResponseEntity.ok(CommonResponse.success(employeeService.summary(), "Summary fetched successfully"));
    }

    @GetMapping("/admins")
    public ResponseEntity<CommonResponse<List<AdminOption>>> admins() {
        return ResponseEntity.ok(CommonResponse.success(employeeService.adminOptions(), "Admins fetched successfully"));
    }

    @GetMapping("/{id}")
    public ResponseEntity<CommonResponse<EmployeeResponse>> get(@PathVariable Long id) {
        return ResponseEntity.ok(CommonResponse.success(employeeService.get(id), "Employee fetched successfully"));
    }

    @PutMapping("/{id}")
    public ResponseEntity<CommonResponse<EmployeeActionResponse>> update(@PathVariable Long id,
                                                                         @RequestBody UpdateEmployeeRequest request) {
        return ResponseEntity.ok(CommonResponse.success(employeeService.update(id, request), "Employee updated successfully"));
    }

    @PatchMapping("/{id}/status")
    public ResponseEntity<CommonResponse<EmployeeResponse>> changeStatus(@PathVariable Long id,
                                                                         @RequestBody StatusChangeRequest request) {
        return ResponseEntity.ok(CommonResponse.success(employeeService.changeStatus(id, request), "Employee status updated"));
    }

    @PostMapping("/{id}/reset-password")
    public ResponseEntity<CommonResponse<EmployeeActionResponse>> resetPassword(@PathVariable Long id) {
        return ResponseEntity.ok(CommonResponse.success(employeeService.resetPassword(id), "Password reset"));
    }

    @PutMapping("/{id}/permissions")
    public ResponseEntity<CommonResponse<EmployeeResponse>> updatePermissions(@PathVariable Long id,
                                                                              @RequestBody PermissionOverrideRequest request) {
        return ResponseEntity.ok(CommonResponse.success(employeeService.updatePermissions(id, request), "Permissions updated"));
    }

    @GetMapping("/{id}/shift-overrides")
    public ResponseEntity<CommonResponse<List<ShiftOverrideResponse>>> shiftOverrides(@PathVariable Long id) {
        return ResponseEntity.ok(CommonResponse.success(employeeService.listShiftOverrides(id), "Shift overrides fetched"));
    }

    @PostMapping("/{id}/shift-overrides")
    public ResponseEntity<CommonResponse<ShiftOverrideResponse>> addShiftOverride(@PathVariable Long id,
                                                                                  @RequestBody ShiftOverrideRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(CommonResponse.created(employeeService.addShiftOverride(id, request), "Shift override added"));
    }
}
