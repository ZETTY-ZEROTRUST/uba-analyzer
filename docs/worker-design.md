# Loki ingestion and asynchronous UBA Worker

## Status and boundaries

Target architecture for Java 21 / Spring Boot. Only bootstrap, SecurityEvent and a partial range-query extractor currently exist. Tail, reconciliation, aggregation, persistence, model calls and detection logging remain to implement. See project-structure.md for package ownership.

Backend records authentication and protected-data access as INFO business events. Nginx records access. Alloy ships both to Loki. UBA owns model assessment and emits WARN detection events. Operational errors retain their appropriate levels. No verdict callback to Backend is part of this milestone, and UBA has no Backend DB or Redis access.

## Extraction and transformation

Target selectors are `{service="zetty-backend",stream="security"}` and `{service="zetty-nginx",stream="access"}`. Validate these labels against deployment. Never ingest `{service="zetty-uba",stream="detection"}` into analysis.

LokiLogExtractor will use WebSocket /loki/api/v1/tail for timely collection and /loki/api/v1/query_range for startup, reconnect and periodic reconciliation. Inspect dropped_entries, parse failures and saturated limits; split ranges and report incomplete coverage. Keep event time, Loki time and collection time distinct. Retention expiry limits recovery.

SessionActivityTransformer joins Nginx and Spring by request_id, groups authenticated events by auditSessionKey, and deduplicates Spring eventId across delivery paths. Reject conflicting events. Count HTTP_ACCESS once; internal LOGIN and denial events add context. Null session keys remain separate unauthenticated context. 404 does not establish ownership, and 200 does not prove disclosure. Docker peer_ip or a supplied header is not verified source IP.

Compute bounded counts, route distribution, denial ratios, target diversity counts and timing. Do not assign handwritten risk scores. Keep raw identifiers, credentials, financial data, evaluation labels and scenario names out of cloud inputs.

## Durable jobs and external calls

SecurityPipelineRunner uses AnalysisJobRepository to atomically create a job, inputs and initial history. Initial experimental settings are a fixed five-second merge window, five minutes of context, three concurrent calls, 15-second call timeout, 30-second lease, and up to two retries. These values need measurement.

Seal inputs and features before the first call. Preserve the same minimized payload and versions on retries. Existing four-table DDL needs verification of how the sealed payload is persisted and reconstructed before execution is implemented; event references alone do not preserve features after Loki retention expires.

UbaScheduler triggers bounded dispatch and recovery. AnalysisWorker claims a job using a short transaction and SKIP LOCKED, creates its active attempt and commits. DecisionModelClient calls the cloud outside the transaction. Completion checks active attempt, status and lease in a new short transaction and saves the verdict, attempt and post-transition history together. Late responses cannot overwrite newer attempts. Timeouts and malformed responses remain unevaluated. Provider and model are not selected.

The four tables remain analysis_jobs (current), analysis_inputs and analysis_attempts (detail), analysis_job_history (history). SQL is manually managed. This is a durable database job queue informed by outbox principles; external calls are not exactly once.

## Detection output and alerting

After a committed SUSPICIOUS result, AnalysisWorker will emit structured WARN with eventType=ANOMALY_DETECTED, jobId, attemptId, verdict and detection time. Use a named logger with additivity=false and a dedicated zetty-detection.log appender. Keep high-cardinality IDs in JSON fields, not Loki labels. No new AlertNotifier class is required.

Alloy ships detection logs with service=zetty-uba and stream=detection. Grafana Alerting queries Loki for ANOMALY_DETECTED / SUSPICIOUS. Alerts have collection and evaluation delay; continuous firing does not guarantee a notification per job. No Grafana PostgreSQL datasource or Backend forwarding endpoint is required.

A crash after database commit but before log output can lose an alert event. This milestone accepts that delivery limitation. Reliable publication would require durable publication state and retries, with job-level deduplication. Log output is not acknowledgement from Loki.

## Validation

Test duplicate ingestion, null sessions, joins, late events and incomplete windows; transactional rollback, concurrent claims, lease expiry and stale completion; model timeouts, malformed output and bounded concurrency; and committed detection logs through Alloy/Loki/Grafana. Measure ingestion delay, queue delay, model latency, alert delay and known token costs separately. Evaluate precision, recall and unevaluated rate with independent synthetic ground truth. Mocks do not establish real-model accuracy.

References: https://grafana.com/docs/loki/latest/reference/loki-http-api/ and https://docs.spring.io/spring-boot/how-to/application.html
