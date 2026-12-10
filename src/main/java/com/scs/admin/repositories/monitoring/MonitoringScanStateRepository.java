package com.scs.admin.repositories.monitoring;

import com.scs.admin.entities.monitoring.MonitoringScanState;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MonitoringScanStateRepository extends JpaRepository<MonitoringScanState, String> {
}
