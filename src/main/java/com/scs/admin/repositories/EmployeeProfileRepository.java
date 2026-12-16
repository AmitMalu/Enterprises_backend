package com.scs.admin.repositories;

import com.scs.admin.entities.EmployeeProfile;
import com.scs.admin.entities.EmployeeStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface EmployeeProfileRepository
        extends JpaRepository<EmployeeProfile, Long>, JpaSpecificationExecutor<EmployeeProfile> {

    Optional<EmployeeProfile> findByAdminUserId(String adminUserId);

    Optional<EmployeeProfile> findByEmployeeCode(String employeeCode);

    boolean existsByDepartment_Id(Long departmentId);

    List<EmployeeProfile> findByDepartment_Id(Long departmentId);

    boolean existsByShift_Id(Long shiftId);

    /** Employee count per department; parentAccount null = all admins (SuperAdmin view). */
    @Query("""
            SELECT p.department.id, COUNT(p)
            FROM EmployeeProfile p
            WHERE (:parentAccount IS NULL OR p.parentAccount = :parentAccount)
            GROUP BY p.department.id
            """)
    List<Object[]> countByDepartment(@Param("parentAccount") String parentAccount);

    @Query("""
            SELECT COUNT(p)
            FROM EmployeeProfile p
            WHERE (:parentAccount IS NULL OR p.parentAccount = :parentAccount)
              AND p.status = :status
            """)
    long countByStatus(@Param("parentAccount") String parentAccount, @Param("status") EmployeeStatus status);
}
