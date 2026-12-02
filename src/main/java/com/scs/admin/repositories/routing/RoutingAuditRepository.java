package com.scs.admin.repositories.routing;

import com.scs.admin.entities.routing.RoutingAudit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RoutingAuditRepository extends JpaRepository<RoutingAudit, Long> {

    @Query("SELECT a FROM RoutingAudit a WHERE (:profileId IS NULL OR a.profileId = :profileId) ORDER BY a.createdAt DESC, a.id DESC")
    Page<RoutingAudit> search(@Param("profileId") Long profileId, Pageable pageable);
}
