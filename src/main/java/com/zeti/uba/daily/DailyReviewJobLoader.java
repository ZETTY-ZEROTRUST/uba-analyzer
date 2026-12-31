package com.zeti.uba.daily;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zeti.uba.model.entity.AnalysisJob;
import com.zeti.uba.model.entity.AnalysisJobHistory;
import com.zeti.uba.repository.AnalysisJobHistoryRepository;
import com.zeti.uba.repository.AnalysisJobRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

@Service
public class DailyReviewJobLoader {
    public static final String KIND = "DAILY_REVIEW";
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final int MAX_SESSIONS = 24;

    private static final String DAILY_SESSIONS = """
            WITH source AS (
                SELECT input_snapshot -> 'modelPayload' -> 'sessions' -> 0 AS metrics,
                       input_snapshot -> 'localReferences' -> (
                           input_snapshot -> 'modelPayload' -> 'sessions' -> 0 ->> 'ref'
                       ) AS identity,
                       CAST(input_snapshot ->> 'openedAt' AS timestamptz) AS opened_at
                FROM public.analysis_jobs
                WHERE input_snapshot ->> 'jobKind' = 'SHORT_WINDOW'
                  AND CAST(input_snapshot ->> 'openedAt' AS timestamptz) >= ?
                  AND CAST(input_snapshot ->> 'openedAt' AS timestamptz) < ?
                  AND created_at < ?
            ), summaries AS (
                SELECT identity ->> 'auditSessionKey' AS session_key, metrics ->> 'role' AS role,
                       sum(CAST(metrics ->> 'requestCount' AS bigint)) AS requests,
                       sum(CAST(metrics ->> 'notFoundCount' AS bigint)) AS not_found,
                       sum(CAST(metrics ->> 'protectedDataAccessRequestCount' AS bigint)) AS protected_reads,
                       sum(CAST(metrics ->> 'protectedDataAccessSuccessCount' AS bigint)) AS protected_success,
                       sum(CAST(metrics ->> 'detailRequestCount' AS bigint)) AS detail_requests,
                       sum(CAST(metrics ->> 'detailSuccessCount' AS bigint)) AS detail_success,
                       sum(CAST(metrics ->> 'detailNotFoundCount' AS bigint)) AS detail_not_found,
                       max(CAST(metrics ->> 'detailDistinctResourceCount' AS bigint)) AS max_detail_resources,
                       max(CAST(metrics ->> 'protectedDistinctResourceCount' AS bigint)) AS max_protected_resources,
                       max(CAST(metrics ->> 'precedingLoginFailureCount' AS bigint)) AS prior_login_failures,
                       max(CAST(metrics ->> 'distinctForwardedClaimCount' AS bigint)) AS max_forwarded_claims,
                       max(CAST(metrics ->> 'distinctObservedPeerCount' AS bigint)) AS max_observed_peers,
                       max(CAST(metrics ->> 'requestCount' AS bigint)) AS max_window_requests,
                       count(*) FILTER (WHERE metrics ? 'detailRequestCount') AS enriched_windows,
                       count(*) FILTER (
                           WHERE CAST(metrics ->> 'distinctForwardedClaimCount' AS bigint) > 1
                       ) AS forwarded_change_windows,
                       count(*) FILTER (
                           WHERE CAST(metrics ->> 'distinctObservedPeerCount' AS bigint) > 1
                       ) AS peer_change_windows,
                       count(*) FILTER (WHERE metrics ->> 'metricsTruncated' = 'true') AS truncated_windows,
                       CASE WHEN count(DISTINCT identity ->> 'userId') = 1
                           THEN max(CAST(identity ->> 'userId' AS bigint))
                           ELSE NULL END AS user_id,
                       (array_agg(identity ->> 'observedPeerIpLast' ORDER BY opened_at DESC)
                           FILTER (WHERE identity ->> 'observedPeerIpLast' IS NOT NULL))[1]
                           AS observed_peer_ip_sample,
                       (array_agg(identity ->> 'forwardedClaimLast' ORDER BY opened_at DESC)
                           FILTER (WHERE identity ->> 'forwardedClaimLast' IS NOT NULL))[1]
                           AS forwarded_claim_sample,
                       count(*) AS windows,
                       count(*) FILTER (WHERE CAST(metrics ->> 'notFoundCount' AS bigint) > 0) AS denial_windows,
                       count(*) FILTER (
                           WHERE CAST(metrics ->> 'protectedDataAccessRequestCount' AS bigint) > 0
                       ) AS protected_windows
                FROM source
                WHERE identity ->> 'auditSessionKey' IS NOT NULL
                GROUP BY session_key, role
            )
            SELECT *, count(*) OVER () AS observed_sessions
            FROM summaries
            WHERE role IN ('ADMIN', 'CUSTOMER')
            ORDER BY greatest(not_found, protected_reads) DESC, requests DESC, session_key, role
            LIMIT ?
            """;

    private final JdbcTemplate jdbc;
    private final AnalysisJobRepository jobs;
    private final AnalysisJobHistoryRepository history;
    private final ObjectMapper mapper;

    public DailyReviewJobLoader(JdbcTemplate jdbc, AnalysisJobRepository jobs,
                                AnalysisJobHistoryRepository history, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.history = history;
        this.mapper = mapper;
    }

    @Transactional
    public boolean createFor(LocalDate date) {
        // Serialize producers for this observation date. The unique index is the final guard.
        boolean locked = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT pg_try_advisory_xact_lock(1514553921, ?)", Boolean.class,
                Math.toIntExact(date.toEpochDay())));
        if (!locked || jobs.existsDailyReview(date.toString())) {
            return false;
        }

        Instant now = Instant.now();
        Instant start = date.atStartOfDay(KST).toInstant();
        Instant end = date.plusDays(1).atStartOfDay(KST).toInstant();
        var rows = jdbc.queryForList(DAILY_SESSIONS, Timestamp.from(start),
                Timestamp.from(end), Timestamp.from(now), MAX_SESSIONS);
        if (rows.isEmpty()) {
            return false;
        }

        var snapshot = mapper.createObjectNode();
        snapshot.put("jobKind", KIND);
        snapshot.put("observationDate", date.toString());
        snapshot.put("sourceStart", start.toString());
        snapshot.put("sourceEnd", end.toString());
        snapshot.put("sourceCutoff", now.toString());
        var payload = snapshot.putObject("modelPayload");
        payload.put("evaluationType", KIND);
        payload.put("date", date.toString());
        var coverage = payload.putObject("coverage");
        coverage.put("eligibleObservedSessions", ((Number) rows.getFirst().get("observed_sessions")).longValue());
        coverage.put("includedSessions", rows.size());
        coverage.put("loginAndPostLogin", "PARTIAL_WHEN_OBSERVED");
        coverage.put("sessionSourceChanges", "PARTIAL_WHEN_OBSERVED");
        var sessions = payload.putArray("sessions");
        var localReferences = snapshot.putObject("localReferences");
        int admins = 0;
        int customers = 0;
        for (var row : rows) {
            String role = (String) row.get("role");
            String ref = "ADMIN".equals(role) ? "A" + ++admins : "C" + ++customers;
            var item = sessions.addObject();
            item.put("ref", ref);
            item.put("role", role);
            item.put("requestCount", ((Number) row.get("requests")).longValue());
            item.put("notFoundCount", ((Number) row.get("not_found")).longValue());
            item.put("protectedDataAccessRequestCount", ((Number) row.get("protected_reads")).longValue());
            item.put("protectedDataAccessSuccessCount", ((Number) row.get("protected_success")).longValue());
            putNullable(item, "detailRequestCount", row.get("detail_requests"));
            putNullable(item, "detailSuccessCount", row.get("detail_success"));
            putNullable(item, "detailNotFoundCount", row.get("detail_not_found"));
            putNullable(item, "maxDetailDistinctResourceCount", row.get("max_detail_resources"));
            putNullable(item, "maxProtectedDistinctResourceCount", row.get("max_protected_resources"));
            putNullable(item, "precedingLoginFailureCount", row.get("prior_login_failures"));
            putNullable(item, "maxDistinctForwardedClaimCount", row.get("max_forwarded_claims"));
            putNullable(item, "maxDistinctObservedPeerCount", row.get("max_observed_peers"));
            item.put("maxFiveSecondRequestCount", ((Number) row.get("max_window_requests")).longValue());
            item.put("enrichedWindowCount", ((Number) row.get("enriched_windows")).longValue());
            item.put("windowsWithForwardedClaimChanges", ((Number) row.get("forwarded_change_windows")).longValue());
            item.put("windowsWithObservedPeerChanges", ((Number) row.get("peer_change_windows")).longValue());
            item.put("truncatedWindowCount", ((Number) row.get("truncated_windows")).longValue());
            item.put("windowCount", ((Number) row.get("windows")).longValue());
            item.put("windowsWithNotFound", ((Number) row.get("denial_windows")).longValue());
            item.put("windowsWithProtectedAccess", ((Number) row.get("protected_windows")).longValue());
            var reference = localReferences.putObject(ref);
            reference.put("auditSessionKey", (String) row.get("session_key"));
            putNullable(reference, "userId", row.get("user_id"));
            reference.put("observedPeerIpSample", (String) row.get("observed_peer_ip_sample"));
            reference.put("forwardedClaimSample", (String) row.get("forwarded_claim_sample"));
        }

        var job = jobs.saveAndFlush(new AnalysisJob(snapshot, now));
        var state = mapper.createObjectNode();
        state.put("status", job.getStatus().name());
        state.put("jobKind", KIND);
        state.put("observationDate", date.toString());
        state.set("coverage", coverage.deepCopy());
        history.save(new AnalysisJobHistory(job.getJobId(), "CREATED", 1, state, now, "uba-daily", null));
        return true;
    }

    private static void putNullable(com.fasterxml.jackson.databind.node.ObjectNode node,
                                    String key, Object value) {
        if (value == null) {
            node.putNull(key);
        } else {
            node.put(key, ((Number) value).longValue());
        }
    }
}
