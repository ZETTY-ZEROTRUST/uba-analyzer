package com.zeti.uba.worker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zeti.uba.client.JevClient;
import com.zeti.uba.model.entity.AnalysisJob;
import com.zeti.uba.model.entity.AnalysisJobHistory;
import com.zeti.uba.repository.AnalysisJobHistoryRepository;
import com.zeti.uba.repository.AnalysisJobRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
public class AnalysisJobExecutionService {
    private static final int MAX_ATTEMPTS = 3;
    private static final long LEASE_SECONDS = 45;

    private final AnalysisJobRepository jobs;
    private final AnalysisJobHistoryRepository history;
    private final ObjectMapper mapper;

    public AnalysisJobExecutionService(AnalysisJobRepository jobs,
                                       AnalysisJobHistoryRepository history,
                                       ObjectMapper mapper) {
        this.jobs = jobs;
        this.history = history;
        this.mapper = mapper;
    }

    @Transactional
    public Optional<Claim> claim() {
        var expired = jobs.lockExpired();
        if (expired.isPresent()) {
            AnalysisJob job = expired.get();
            failOrRetry(job, "LEASE_EXPIRED", true, Instant.now());
            return Optional.empty();
        }

        return jobs.lockReady().map(job -> {
            Instant now = Instant.now();
            job.claim(now, now.plusSeconds(LEASE_SECONDS));
            append(job, "CLAIMED", null, null, now);
            var snapshot = job.getInputSnapshot();
            return new Claim(job.getJobId(), job.getAttemptCount(),
                    snapshot.path("jobKind").asText(), snapshot.path("modelPayload"),
                    snapshot.path("localReferences"));
        });
    }

    @Transactional
    public boolean complete(Claim claim, JevClient.Result result) {
        var job = jobs.lockById(claim.jobId()).orElseThrow();
        Instant now = Instant.now();
        if (!job.isCurrentAttempt(claim.attempt(), now)) {
            return false;
        }
        job.complete(result.verdict(), now);
        append(job, "COMPLETED", null, result, now);
        return true;
    }

    @Transactional
    public void fail(Claim claim, String code, boolean retryable) {
        var job = jobs.lockById(claim.jobId()).orElseThrow();
        Instant now = Instant.now();
        if (job.isCurrentAttempt(claim.attempt(), now)) {
            failOrRetry(job, code, retryable, now);
        }
    }

    private void failOrRetry(AnalysisJob job, String code, boolean retryable, Instant now) {
        if (retryable && job.getAttemptCount() < MAX_ATTEMPTS
                && !"DAILY_REVIEW".equals(job.getInputSnapshot().path("jobKind").asText())) {
            job.retryAt(now.plusSeconds(5L * job.getAttemptCount()), now);
            append(job, "RETRY_SCHEDULED", code, null, now);
        } else {
            job.fail(now);
            append(job, "FAILED", code, null, now);
        }
    }

    private void append(AnalysisJob job, String type, String reason, JevClient.Result result, Instant now) {
        var state = mapper.createObjectNode();
        state.put("status", job.getStatus().name());
        state.put("attemptCount", job.getAttemptCount());
        state.put("verdict", job.getVerdict());
        if (job.getRetryAt() != null) {
            state.put("retryAt", job.getRetryAt().toString());
        }
        if (job.getLeaseExpiresAt() != null) {
            state.put("leaseExpiresAt", job.getLeaseExpiresAt().toString());
        }
        if (result != null) {
            state.put("model", result.model());
            state.put("confidence", result.confidence());
            state.put("inputTokens", result.inputTokens());
            state.set("sessionVerdicts", mapper.valueToTree(result.sessionVerdicts()));
        }
        history.save(new AnalysisJobHistory(job.getJobId(), type, 1, state, now, "uba-worker", reason));
    }

    public record Claim(UUID jobId, int attempt, String jobKind, JsonNode modelPayload,
                        JsonNode localReferences) {}
}
