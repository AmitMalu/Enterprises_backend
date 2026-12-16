package com.scs.admin.entities;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * A department an employee can belong to (Operations, Accounts, KYC, Sales, ...).
 * Departments live in the database so new ones (for example Risk for chargebacks) need no code change.
 *
 * defaultPermissions is the starting menu permission set (comma separated 4-character codes, the same
 * format as AdminUser.permission) that every employee of the department receives.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "department_master")
public class DepartmentMaster {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "code", nullable = false, unique = true, length = 20)
    private String code;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "description", length = 255)
    private String description;

    @Column(name = "default_permissions", length = 2000)
    private String defaultPermissions;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "department_scope", joinColumns = @JoinColumn(name = "department_id"))
    @Column(name = "scope", nullable = false, length = 20)
    @Enumerated(EnumType.STRING)
    private Set<DepartmentScopeType> scopes = new LinkedHashSet<>();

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
