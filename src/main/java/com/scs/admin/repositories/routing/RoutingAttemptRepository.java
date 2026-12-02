package com.scs.admin.repositories.routing;

import com.scs.admin.entities.routing.RoutingAttempt;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface RoutingAttemptRepository extends JpaRepository<RoutingAttempt, Long> {

    @Query("SELECT a FROM RoutingAttempt a ORDER BY a.createdAt DESC, a.id DESC")
    Page<RoutingAttempt> latest(Pageable pageable);

    /**
     * What a vendor of a routing has taken since a moment: [count, amount]. Pending and successful attempts count;
     * failed and not-processed ones do not.
     */
    @Query("SELECT COUNT(a), COALESCE(SUM(a.amount), 0) FROM RoutingAttempt a "
            + "WHERE a.profileId = :profileId AND a.vendorId = :vendorId AND a.createdAt >= :since "
            + "AND a.status IN ('PENDING', 'SUCCESS')")
    List<Object[]> usageSince(@Param("profileId") Long profileId, @Param("vendorId") String vendorId,
                              @Param("since") LocalDateTime since);

    /** The attempts of one transaction, newest first. */
    @Query("SELECT a FROM RoutingAttempt a WHERE a.transactionRef = :ref ORDER BY a.id DESC")
    List<RoutingAttempt> findByTransactionRef(@Param("ref") String ref);
}
