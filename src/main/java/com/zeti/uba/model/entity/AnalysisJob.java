package com.zeti.uba.model.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
@Table(name = "analysis_jobs", schema = "public")
public class AnalysisJob {
    public enum Status {
        PENDING, PROCESSING, RETRY_WAIT, COMPLETED, FAILED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "job_id", nullable = false, updatable = false)
    private UUID jobId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private Status status;

    @Column(name = "verdict", length = 30)
    private String verdict;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "input_snapshot", nullable = false, updatable = false, columnDefinition = "jsonb")
    private JsonNode inputSnapshot;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "retry_at")
    private Instant retryAt;

    @Column(name = "lease_expires_at")
    private Instant leaseExpiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    protected AnalysisJob() {
    }

    public AnalysisJob(JsonNode inputSnapshot, Instant now) {
        if (!Objects.requireNonNull(inputSnapshot, "inputSnapshot").isObject()) {
            throw new IllegalArgumentException("inputSnapshot must be a JSON object");
        }
        this.inputSnapshot = inputSnapshot.deepCopy();
        this.status = Status.PENDING;
        this.createdAt = Objects.requireNonNull(now, "now");
        this.updatedAt = now;
    }

    public void claim(Instant now, Instant leaseUntil) {
        if (status != Status.PENDING && (status != Status.RETRY_WAIT || retryAt.isAfter(now))) {
            throw new IllegalStateException("Analysis job is not ready");
        }
        status = Status.PROCESSING;
        attemptCount++;
        retryAt = null;
        leaseExpiresAt = leaseUntil;
        updatedAt = now;
    }

    public boolean isCurrentAttempt(int attempt, Instant now) {
        return status == Status.PROCESSING && attemptCount == attempt && leaseExpiresAt.isAfter(now);
    }

    public void complete(String result, Instant now) {
        requireProcessing();
        verdict = Objects.requireNonNull(result, "verdict");
        finish(Status.COMPLETED, now);
    }

    public void retryAt(Instant nextAttempt, Instant now) {
        requireProcessing();
        status = Status.RETRY_WAIT;
        retryAt = Objects.requireNonNull(nextAttempt, "nextAttempt");
        leaseExpiresAt = null;
        updatedAt = now;
    }

    public void fail(Instant now) {
        requireProcessing();
        finish(Status.FAILED, now);
    }

    private void requireProcessing() {
        if (status != Status.PROCESSING) {
            throw new IllegalStateException("Analysis job is not processing");
        }
    }

    private void finish(Status terminalStatus, Instant now) {
        status = terminalStatus;
        leaseExpiresAt = null;
        finishedAt = now;
        updatedAt = now;
    }

    public UUID getJobId() {
        return jobId;
    }

    public Status getStatus() {
        return status;
    }

    public String getVerdict() {
        return verdict;
    }

    public JsonNode getInputSnapshot() {
        return inputSnapshot.deepCopy();
    }

    public int getAttemptCount() {
        return attemptCount;
    }

    public Instant getRetryAt() {
        return retryAt;
    }

    public Instant getLeaseExpiresAt() {
        return leaseExpiresAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }
}
