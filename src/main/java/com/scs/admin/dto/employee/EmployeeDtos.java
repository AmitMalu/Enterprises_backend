package com.scs.admin.dto.employee;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

/** Request and response shapes for Employee Management, Departments and Shifts. */
public final class EmployeeDtos {

    private EmployeeDtos() {
    }

    // ------------------------------------------------------------------ employees

    /**
     * parentAccount is only used when the caller is SuperAdmin (which Admin the employee belongs to);
     * an Admin always creates under their own account. weeklyOff = day names such as ["SUNDAY"];
     * null means the default (Sunday), an empty list means no weekly off.
     */
    public record CreateEmployeeRequest(String name, String email, String mobileNumber, Long departmentId,
                                        LocalDate joiningDate, Long shiftId, String designation,
                                        List<String> weeklyOff, List<String> extraPermissions,
                                        List<String> removedPermissions, String parentAccount) {
    }

    /** Any field left null is not changed. Changing departmentId re-applies the department's permission preset. */
    public record UpdateEmployeeRequest(String name, String email, Long departmentId, Long shiftId,
                                        String designation, LocalDate joiningDate, List<String> weeklyOff) {
    }

    /** status: ACTIVE, INACTIVE or SUSPENDED. exitDate is used for INACTIVE (default today). */
    public record StatusChangeRequest(String status, LocalDate exitDate, String reason) {
    }

    public record PermissionOverrideRequest(List<String> extraPermissions, List<String> removedPermissions) {
    }

    /** One day on which the employee may log in outside the shift. Times empty = the whole day. */
    public record ShiftOverrideRequest(LocalDate date, LocalTime allowedFrom, LocalTime allowedTo, String reason) {
    }

    public record ShiftOverrideResponse(Long id, LocalDate date, LocalTime allowedFrom, LocalTime allowedTo,
                                        String reason, String grantedBy, LocalDateTime createdOn) {
    }

    public record EmployeeResponse(Long id, String adminUserId, String employeeCode, String name, String email,
                                   String mobileNumber, Long departmentId, String departmentCode,
                                   String departmentName, String designation, LocalDate joiningDate,
                                   LocalDate exitDate, Long shiftId, String shiftName, String shiftLabel,
                                   List<String> weeklyOff, String status, String parentAccount,
                                   String permissions, String presetPermissions, String extraPermissions,
                                   String removedPermissions, Boolean mustChangePassword,
                                   LocalDateTime createdOn, String createdBy, LocalDateTime lastEditedOn,
                                   String editedBy) {
    }

    /**
     * The temporary password is never returned. emailRequested / smsRequested tell whether a message was handed
     * to the mail / SMS service; smsNote explains when the SMS was skipped. warnings lists non-fatal things
     * the admin should know about.
     */
    public record EmployeeActionResponse(EmployeeResponse employee, boolean emailRequested, boolean smsRequested,
                                         String smsNote, List<String> warnings) {
    }

    public record DepartmentCount(Long departmentId, String code, String name, String description, long count) {
    }

    public record EmployeeSummary(long total, long active, long inactive, long suspended,
                                  List<DepartmentCount> departments) {
    }

    /** For SuperAdmin: which Admin accounts an employee can be created under. */
    public record AdminOption(String id, String name) {
    }

    // ------------------------------------------------------------------ departments

    /** code cannot change after it is created. scopes: EMPLOYEE, CHARGEBACK, INVOICE. */
    public record DepartmentRequest(String code, String name, String description, String defaultPermissions,
                                    List<String> scopes, Boolean active, Boolean applyToEmployees) {
    }

    public record DepartmentResponse(Long id, String code, String name, String description,
                                     String defaultPermissions, List<String> scopes, boolean active,
                                     long employeeCount) {
    }

    // ------------------------------------------------------------------ shifts

    public record ShiftRequest(String code, String name, LocalTime startTime, LocalTime endTime,
                               Boolean alwaysOpen, Boolean active) {
    }

    public record ShiftResponse(Long id, String code, String name, LocalTime startTime, LocalTime endTime,
                                boolean alwaysOpen, boolean active, String label) {
    }
}
