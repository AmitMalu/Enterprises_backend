package com.scs.admin.repositories.monitoring;

import com.scs.admin.entities.monitoring.MonitoringRule;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface MonitoringRuleRepository extends JpaRepository<MonitoringRule, Long> {

    List<MonitoringRule> findAllByOrderByIdAsc();

    List<MonitoringRule> findByActiveTrue();
}
