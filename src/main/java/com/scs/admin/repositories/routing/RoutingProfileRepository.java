package com.scs.admin.repositories.routing;

import com.scs.admin.entities.routing.RoutingProfile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface RoutingProfileRepository extends JpaRepository<RoutingProfile, Long> {

    @Query("SELECT DISTINCT p FROM RoutingProfile p JOIN FETCH p.subProduct sp LEFT JOIN FETCH p.vendors pv "
            + "LEFT JOIN FETCH pv.vendor WHERE (:subProductId IS NULL OR sp.id = :subProductId) ORDER BY p.name")
    List<RoutingProfile> findAllWithVendors(@Param("subProductId") String subProductId);

    @Query("SELECT DISTINCT p FROM RoutingProfile p JOIN FETCH p.subProduct LEFT JOIN FETCH p.vendors pv "
            + "LEFT JOIN FETCH pv.vendor WHERE p.id = :id")
    Optional<RoutingProfile> findByIdWithVendors(@Param("id") Long id);

    @Query("SELECT COUNT(p) > 0 FROM RoutingProfile p WHERE p.subProduct.id = :subProductId "
            + "AND LOWER(p.name) = LOWER(:name) AND (:excludeId IS NULL OR p.id <> :excludeId)")
    boolean nameTaken(@Param("subProductId") String subProductId, @Param("name") String name,
                      @Param("excludeId") Long excludeId);

    /** Rows of [subProductId, number of routings]. */
    @Query("SELECT p.subProduct.id, COUNT(p) FROM RoutingProfile p GROUP BY p.subProduct.id")
    List<Object[]> countPerSubProduct();

    @Query("SELECT COUNT(pv) FROM RoutingProfileVendor pv WHERE pv.vendor.id = :vendorId "
            + "AND pv.profile.subProduct.id = :subProductId")
    long countVendorUse(@Param("subProductId") String subProductId, @Param("vendorId") String vendorId);
}
