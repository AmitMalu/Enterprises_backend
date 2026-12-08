package com.scs.admin.repositories.routing;

import com.scs.admin.entities.routing.RoutingAssignment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface RoutingAssignmentRepository extends JpaRepository<RoutingAssignment, Long> {

    @Query("SELECT a FROM RoutingAssignment a JOIN FETCH a.profile p "
            + "WHERE a.subProduct.id = :subProductId AND a.accountType = :type AND a.accountId = :accountId")
    Optional<RoutingAssignment> findForAccount(@Param("subProductId") String subProductId,
                                               @Param("type") String type,
                                               @Param("accountId") String accountId);

    @Query("SELECT a FROM RoutingAssignment a WHERE a.profile.id = :profileId ORDER BY a.accountType, a.accountId")
    List<RoutingAssignment> findByProfile(@Param("profileId") Long profileId);

    @Query("SELECT a FROM RoutingAssignment a JOIN FETCH a.profile p "
            + "WHERE a.subProduct.id = :subProductId AND a.accountType = :type")
    List<RoutingAssignment> findBySubProductAndType(@Param("subProductId") String subProductId,
                                                    @Param("type") String type);

    @Query("SELECT a.profile.id, COUNT(a) FROM RoutingAssignment a GROUP BY a.profile.id")
    List<Object[]> countPerProfile();

    /** Rows of [subProductId, accountType, count]. */
    @Query("SELECT a.subProduct.id, a.accountType, COUNT(a) FROM RoutingAssignment a "
            + "GROUP BY a.subProduct.id, a.accountType")
    List<Object[]> countPerSubProductAndType();

    @Query("SELECT COUNT(a) FROM RoutingAssignment a WHERE a.profile.id = :profileId")
    long countByProfile(@Param("profileId") Long profileId);
}
