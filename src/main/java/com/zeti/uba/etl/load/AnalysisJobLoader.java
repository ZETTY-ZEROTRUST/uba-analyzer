package com.zeti.uba.etl.load;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zeti.uba.model.dto.SessionWindowSummary;
import com.zeti.uba.model.entity.AnalysisInput;
import com.zeti.uba.model.entity.AnalysisJob;
import com.zeti.uba.model.entity.AnalysisJobHistory;
import com.zeti.uba.repository.AnalysisInputRepository;
import com.zeti.uba.repository.AnalysisJobHistoryRepository;
import com.zeti.uba.repository.AnalysisJobRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@Service
public class AnalysisJobLoader {

    private final AnalysisJobRepository jobs;
    private final AnalysisInputRepository inputs;
    private final AnalysisJobHistoryRepository history;
    private final ObjectMapper mapper;

    public AnalysisJobLoader(AnalysisJobRepository jobs, AnalysisInputRepository inputs,
                             AnalysisJobHistoryRepository history, ObjectMapper mapper) {
        this.jobs = jobs;
        this.inputs = inputs;
        this.history = history;
        this.mapper = mapper;
    }

    @Transactional
    public UUID save(SessionWindowSummary summary) {
        Instant now = Instant.now();
        // The input and history rows reference the job through immediate foreign keys.
        AnalysisJob job = jobs.saveAndFlush(new AnalysisJob(inputSnapshot(summary), now));
        UUID jobId = job.getJobId();

        var inputRows = summary.eventIds().stream()
                .map(eventId -> new AnalysisInput(
                        jobId, eventId, summary.auditSessionKey(), AnalysisInput.Role.CURRENT))
                .toList();
        inputs.saveAll(inputRows);

        ObjectNode state = mapper.createObjectNode();
        state.put("status", job.getStatus().name());
        state.put("attemptCount", job.getAttemptCount());
        state.put("inputCount", inputRows.size());
        history.save(new AnalysisJobHistory(jobId, "CREATED", 1, state, now, "uba-worker", null));

        return jobId;
    }

    private ObjectNode inputSnapshot(SessionWindowSummary summary) {
        String ref = switch (summary.role() == null ? "" : summary.role()) {
            case "ADMIN" -> "A1";
            case "CUSTOMER" -> "C1";
            default -> "S1";
        };

        ObjectNode snapshot = mapper.createObjectNode();
        snapshot.put("jobKind", "SHORT_WINDOW");
        snapshot.put("openedAt", summary.openedAt().toString());
        snapshot.put("closesAt", summary.closesAt().toString());

        ObjectNode payload = snapshot.putObject("modelPayload");
        payload.put("evaluationType", "SHORT_WINDOW");
        payload.put("windowSeconds", Duration.between(summary.openedAt(), summary.closesAt()).toSeconds());
        ObjectNode session = payload.putArray("sessions").addObject();
        session.put("ref", ref);
        session.put("role", summary.role());
        session.put("requestCount", summary.requestCount());
        session.put("metricsTruncated", summary.metricsTruncated());
        session.put("notFoundCount", summary.notFoundCount());
        session.put("protectedDataAccessRequestCount", summary.protectedDataAccessRequestCount());
        session.put("protectedDataAccessSuccessCount", summary.protectedDataAccessSuccessCount());
        session.put("distinctResourceCount", summary.distinctResourceCount());
        session.put("detailRequestCount", summary.detailRequestCount());
        session.put("detailSuccessCount", summary.detailSuccessCount());
        session.put("detailNotFoundCount", summary.detailNotFoundCount());
        session.put("detailDistinctResourceCount", summary.detailDistinctResourceCount());
        session.put("protectedDistinctResourceCount", summary.protectedDistinctResourceCount());
        putNullable(session, "precedingLoginFailureCount", summary.precedingLoginFailureCount());
        putNullable(session, "distinctForwardedClaimCount", summary.distinctForwardedClaimCount());
        putNullable(session, "distinctObservedPeerCount", summary.distinctObservedPeerCount());

        ObjectNode reference = snapshot.putObject("localReferences").putObject(ref);
        reference.put("auditSessionKey", summary.auditSessionKey().toString());
        reference.put("actorKey", summary.actorKey());
        reference.put("observedPeerIpFirst", summary.observedPeerIpFirst());
        reference.put("observedPeerIpLast", summary.observedPeerIpLast());
        reference.put("forwardedClaimFirst", summary.forwardedClaimFirst());
        reference.put("forwardedClaimLast", summary.forwardedClaimLast());
        if (summary.actorUserId() == null) {
            reference.putNull("userId");
        } else {
            reference.put("userId", summary.actorUserId());
        }

        return snapshot;
    }

    private static void putNullable(ObjectNode node, String key, Integer value) {
        if (value == null) {
            node.putNull(key);
        } else {
            node.put(key, value);
        }
    }
}
