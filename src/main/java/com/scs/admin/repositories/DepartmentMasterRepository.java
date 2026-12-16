package com.scs.admin.repositories;

import com.scs.admin.entities.DepartmentMaster;
import com.scs.admin.entities.DepartmentScopeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface DepartmentMasterRepository extends JpaRepository<DepartmentMaster, Long> {

    Optional<DepartmentMaster> findByCode(String code);

    boolean existsByCode(String code);

    boolean existsByCodeAndIdNot(String code, Long id);

    List<DepartmentMaster> findAllByOrderByNameAsc();

    @Query("SELECT DISTINCT d FROM DepartmentMaster d JOIN d.scopes s WHERE s = :scope AND d.active = true ORDER BY d.name")
    List<DepartmentMaster> findActiveByScope(@Param("scope") DepartmentScopeType scope);
}
