package com.scs.admin.repositories;

import com.scs.admin.entities.EmployeeShiftOverride;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;

public interface EmployeeShiftOverrideRepository extends JpaRepository<EmployeeShiftOverride, Long> {

    List<EmployeeShiftOverride> findByEmployeeIdAndOverrideDate(Long employeeId, LocalDate overrideDate);

    List<EmployeeShiftOverride> findTop20ByEmployeeIdOrderByOverrideDateDescIdDesc(Long employeeId);
}
