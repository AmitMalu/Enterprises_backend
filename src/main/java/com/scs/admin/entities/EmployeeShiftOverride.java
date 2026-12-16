package com.scs.admin.entities;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * A one-day permission for an employee to log in outside the normal shift (or on a weekly off).
 * When both times are empty the whole day is allowed.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "employee_shift_override", indexes = {
        @Index(name = "idx_shift_override_employee_date", columnList = "employee_id, override_date")
})
public class EmployeeShiftOverride {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "employee_id", nullable = false)
    private Long employeeId;

    @Column(name = "override_date", nullable = false)
    private LocalDate overrideDate;

    @Column(name = "allowed_from")
    private LocalTime allowedFrom;

    @Column(name = "allowed_to")
    private LocalTime allowedTo;

    @Column(name = "reason", length = 255)
    private String reason;

    @Column(name = "granted_by", length = 100)
    private String grantedBy;

    @CreationTimestamp
    @Column(name = "created_on", nullable = false, updatable = false)
    private LocalDateTime createdOn;
}
