package com.scs.admin.repositories.routing;

import com.scs.admin.entities.routing.RoutingSetting;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RoutingSettingRepository extends JpaRepository<RoutingSetting, String> {
}
