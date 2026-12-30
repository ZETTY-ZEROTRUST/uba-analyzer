package com.zeti.uba.model.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import com.fasterxml.jackson.databind.JsonNode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "analysis_job_history", schema = "public")
public class AnalysisJobHistory {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "history_id", nullable = false, updatable = false)
    private Long historyId;

    @Column(name = "job_id", nullable = false, updatable = false)
    private UUID jobId;

    @Column(name = "event_type", nullable = false, updatable = false, length = 50)
    private String eventType;

    @Column(name = "schema_version", nullable = false, updatable = false)
    private int schemaVersion;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "snapshot_json", nullable = false, updatable = false, columnDefinition = "jsonb")
    private JsonNode snapshot;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, updatable = false, length = 100)
    private String createdBy;

    @Column(name = "change_reason", updatable = false, length = 255)
    private String changeReason;

    protected AnalysisJobHistory() {
    }

    public AnalysisJobHistory(UUID jobId, String eventType, int schemaVersion, JsonNode snapshot,
                              Instant createdAt, String createdBy, String changeReason) {
        this.jobId = Objects.requireNonNull(jobId, "jobId");
        this.eventType = Objects.requireNonNull(eventType, "eventType");
        if (schemaVersion <= 0) {
            throw new IllegalArgumentException("schemaVersion must be positive");
        }
        if (!Objects.requireNonNull(snapshot, "snapshot").isObject()) {
            throw new IllegalArgumentException("snapshot must be a JSON object");
        }
        this.schemaVersion = schemaVersion;
        this.snapshot = snapshot.deepCopy();
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        this.changeReason = changeReason;
    }

    public Long getHistoryId() {
        return historyId;
    }

    public UUID getJobId() {
        return jobId;
    }

    public String getEventType() {
        return eventType;
    }

    public int getSchemaVersion() {
        return schemaVersion;
    }

    public JsonNode getSnapshot() {
        return snapshot.deepCopy();
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public String getChangeReason() {
        return changeReason;
    }
}
