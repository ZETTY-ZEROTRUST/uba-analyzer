package com.zeti.uba.model.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.io.Serial;
import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

@Embeddable
public class AnalysisInputId implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    @Column(name = "job_id", nullable = false, updatable = false)
    private UUID jobId;

    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    protected AnalysisInputId() {
    }

    public AnalysisInputId(UUID jobId, UUID eventId) {
        this.jobId = Objects.requireNonNull(jobId, "jobId");
        this.eventId = Objects.requireNonNull(eventId, "eventId");
    }

    public UUID getJobId() {
        return jobId;
    }

    public UUID getEventId() {
        return eventId;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof AnalysisInputId id
                && Objects.equals(jobId, id.jobId)
                && Objects.equals(eventId, id.eventId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(jobId, eventId);
    }
}
