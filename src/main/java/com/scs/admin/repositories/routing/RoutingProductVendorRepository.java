package com.scs.admin.repositories.routing;

import com.scs.admin.entities.routing.RoutingProductVendor;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface RoutingProductVendorRepository extends JpaRepository<RoutingProductVendor, Long> {

    @Query("SELECT l FROM RoutingProductVendor l JOIN FETCH l.subProduct sp JOIN FETCH l.vendor v "
            + "WHERE (:subProductId IS NULL OR sp.id = :subProductId) ORDER BY sp.subProductTitle, v.vendorName")
    List<RoutingProductVendor> findAllWithDetails(@Param("subProductId") String subProductId);

    @Query("SELECT l FROM RoutingProductVendor l WHERE l.subProduct.id = :subProductId AND l.vendor.id = :vendorId")
    Optional<RoutingProductVendor> findLink(@Param("subProductId") String subProductId, @Param("vendorId") String vendorId);
}
