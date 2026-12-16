package com.scs.admin.repositories;

import com.scs.admin.entities.AdminUser;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Optional;

public interface AdminUserRepository extends JpaRepository<AdminUser,String>, JpaSpecificationExecutor<AdminUser> {

    Optional<AdminUser> findById(String id);

    boolean existsByMobileNumber(String mobileNumber);

    boolean existsByEmailIdIgnoreCase(String emailId);

}
