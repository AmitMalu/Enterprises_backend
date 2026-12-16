package com.scs.admin.repositories;

import com.scs.admin.entities.ShiftMaster;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ShiftMasterRepository extends JpaRepository<ShiftMaster, Long> {

    Optional<ShiftMaster> findByCode(String code);

    boolean existsByCode(String code);

    boolean existsByCodeAndIdNot(String code, Long id);

    List<ShiftMaster> findAllByOrderByNameAsc();

    List<ShiftMaster> findByActiveTrueOrderByNameAsc();
}
