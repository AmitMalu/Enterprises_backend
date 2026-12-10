package com.scs.admin.entities.monitoring;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** How far the scanner has read one transaction table (last row id seen), and how its last run went. */
@Getter
@Setter
@Entity
@Table(name = "monitoring_scan_state")
public class MonitoringScanState {

    @Id
    @Column(name = "source_table", length = 80)
    private String sourceTable;

    @Column(name = "last_id", nullable = false)
    private Long lastId = 0L;

    /** The last row id when monitoring started on this table: rows up to here are never read. */
    @Column(name = "start_id")
    private Long startId;

    @Column(name = "last_run_at")
    private LocalDateTime lastRunAt;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(name = "rows_added")
    private Long rowsAdded = 0L;
}
