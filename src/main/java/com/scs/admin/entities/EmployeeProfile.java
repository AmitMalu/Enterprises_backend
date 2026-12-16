package com.scs.admin.entities;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * The employee details of an Admin User (AU). The login identity stays in admin_users / user_details;
 * this row only adds the employee side: code, department, designation, shift and status.
 *
 * Permissions: the final menu permission set is
 *     (department default permissions - removedPermissions) + extraPermissions
 * so changing a department can re-apply the new preset and still keep the manual changes visible.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "employee_profile", indexes = {
        @Index(name = "idx_employee_parent", columnList = "parent_account"),
        @Index(name = "idx_employee_department", columnList = "department_id"),
        @Index(name = "idx_employee_status", columnList = "status")
})
public class EmployeeProfile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** admin_users.id of the login account, for example SCS-AU-001. */
    @Column(name = "admin_user_id", nullable = false, unique = true, length = 50)
    private String adminUserId;

    /** The Admin (SCS-AD-xxx) this employee belongs to. Admins only see their own employees. */
    @Column(name = "parent_account", nullable = false, length = 50)
    private String parentAccount;

    @Column(name = "employee_code", nullable = false, unique = true, length = 30)
    private String employeeCode;

    // Copied from the login account so the list can be searched and sorted without joins.
    // EmployeeServiceImpl keeps them in step with admin_users when an employee is edited.
    @Column(name = "full_name", nullable = false, length = 150)
    private String fullName;

    @Column(name = "email", nullable = false, length = 150)
    private String email;

    @Column(name = "mobile_number", nullable = false, length = 15)
    private String mobileNumber;

    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "department_id", nullable = false)
    private DepartmentMaster department;

    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "shift_id", nullable = false)
    private ShiftMaster shift;

    @Column(name = "designation", length = 100)
    private String designation;

    @Column(name = "joining_date", nullable = false)
    private LocalDate joiningDate;

    @Column(name = "exit_date")
    private LocalDate exitDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private EmployeeStatus status = EmployeeStatus.ACTIVE;

    /** Comma separated java.time.DayOfWeek names, for example "SUNDAY" or "SATURDAY,SUNDAY". Empty = no weekly off. */
    @Column(name = "weekly_off", length = 100)
    private String weeklyOff = "SUNDAY";

    /** Menu permission codes added on top of the department preset (comma separated). */
    @Column(name = "extra_permissions", length = 2000)
    private String extraPermissions;

    /** Menu permission codes taken away from the department preset (comma separated). */
    @Column(name = "removed_permissions", length = 2000)
    private String removedPermissions;

    @CreationTimestamp
    @Column(name = "created_on", nullable = false, updatable = false)
    private LocalDateTime createdOn;

    @Column(name = "created_by", length = 100)
    private String createdBy;

    @UpdateTimestamp
    @Column(name = "last_edited_on")
    private LocalDateTime lastEditedOn;

    @Column(name = "edited_by", length = 100)
    private String editedBy;
}
