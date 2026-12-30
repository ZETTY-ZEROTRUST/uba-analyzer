# ZETTY UBA architecture and agent work boundary

This reference adapts the Backend repository's architecture and monitoring decisions to the current UBA repository. Check `README.md` and the source tree for implementation status. The former Python / Elasticsearch / seven-factor / Slack pipeline was removed from local `develop`; historical branches are not evidence that its behavior exists in this worker.

## 1. System responsibilities

1. The Backend authenticates a browser with Redis-backed server sessions, authorizes each loan request, and writes structured JSON security logs. Its authorization decisions remain effective even when UBA is unavailable.
2. Alloy reads the Backend security-log file and sends it to Loki. The Loki label `stream="security"` selects these events. Nginx access logs have `stream="access"` and can be correlated by `request_id`, but are not another copy of Backend requests to count.
3. This separate Java 21 Spring Boot worker reads Loki, reconstructs per-session observation windows, and persists jobs to a dedicated UBA PostgreSQL database. It has no credentials for Backend PostgreSQL or Redis.
4. A configured cloud model evaluates a sealed, minimized feature payload. The worker validates the response and stores the model attempt and job transition. Provider, model, credential, data-handling agreement, and price must be confirmed before a real call.
5. Backend receipt and enforcement of a UBA verdict are a later integration boundary. The worker must not directly invalidate a browser session or reinterpret a model response as an authorization grant.

## 2. Input contract and identity

Read `docs/log-contract.md` and the Backend's `docs/audit-event-design.md`, `RequestLoggingFilter`, `SecurityConfig`, and `AuthFacade` when changing the parser. The three IDs have separate purposes:

- `eventId`: immutable identity of one security-log event; deduplication and conflict checks.
- `request_id`: one HTTP request; links `HTTP_ACCESS` with `LOGIN`, `CSRF_REJECTED`, `ACCESS_DENIED`, and other internal records.
- `auditSessionKey`: login-scoped analysis key; groups an authenticated session and may be absent before login.

Count exactly one `HTTP_ACCESS` event per Backend request. An internal denial explains a status; it is not another HTTP request. `LOGIN` success can introduce an analysis session even though the same request's `HTTP_ACCESS` was logged with no actor at filter entry. A null value means unknown or unavailable, not zero or normal. A 404 does not establish that a target belongs to someone else rather than being absent. HMAC resource keys do not reveal original UUID order, distinct customer count, or raw data returned.

Backend logs deliberately exclude passwords, cookies, source emails, raw URLs and query strings, loan amounts, protected fields, and response bodies. Keep that exclusion when parsing, storing, logging exceptions, and building model prompts. Do not add labels with actor, session, resource, request, or IP IDs to Loki metrics.

## 3. Loki completeness and time

`/loki/api/v1/tail` is a WebSocket for near-real-time observation. Its initial lookback is best-effort. Use `/loki/api/v1/query_range` for startup, reconnect, and periodic reconciliation, with explicit start/end and a bounded limit. Split a full time range instead of silently accepting a truncated response. Inspect `dropped_entries`; a closed socket or malformed JSON must trigger reconciliation, not a normal verdict.

Preserve the original event time, Loki timestamp, and local collection time as different observations. Sort by time plus `eventId`, allow an overlap for late indexing, and deduplicate across tail and range queries. If a gap extends beyond Loki retention, record it as incomplete; do not invent missing events. The existing local setup has a finite rolling log and Loki retention, so recovery is not unlimited.

## 4. Session window and features

Initial experiment values from the Backend design: collection cadence near one second; a fixed five-second merge window after first collection; five minutes of prior context; at most three concurrent model calls; 15-second call timeout; 30-second claim lease; one initial attempt and at most two retries. These are assumptions to measure, not production SLAs or suspicion thresholds.

Create one open `PENDING` job per session. Set `window_end` once at first collection + five seconds and `window_start` at first collection - five minutes. Subsequent events do not extend the deadline. Use new eligible events as `CURRENT`, earlier relevant events as `CONTEXT`, and seal the input before the first call. A repeated poll or tail delivery must not create another job for the same current event. Count requests by `HTTP_ACCESS`, then compute route/section counts, 403/404 rates, distinct pseudonymous-resource **counts**, and timing. These are descriptive measurements; do not recreate the removed hand-written risk score.

Evaluation labels and scenario names remain outside the payload. The first three scenarios have limited observations; the IP-switch fourth scenario stays unevaluated while `peer_ip` is the Docker hop. Compare suspicious and normal cohorts with similar request volume, routes, and denial counts. If observable behavior is indistinguishable, report insufficient evidence.

## 5. Four-table database model

Read `docs/uba-database.md` and the PlantUML ERD before writing a migration.

| Role | Table | Invariant |
|---|---|---|
| Current | `analysis_jobs` | One session-window state; job ID primary key and unique session/window identity |
| Detail | `analysis_inputs` | Event references per job; unique current event ownership to prevent duplicate analysis |
| Detail | `analysis_attempts` | Each external call attempt, status, version, timestamps, token usage, error reason |
| History | `analysis_job_history` | Initial and post-transition snapshots, appended in order |

Store current state in `analysis_jobs` rather than calculating it from history. A current table stays small; searchable one-to-many data belongs in detail tables. History preserves the state after each business event and is never updated in place. Job, detail, and history changes for one transition commit atomically. The history JSON snapshot may contain minimized behavioral features but no personal or financial raw data. Physical foreign keys, uniqueness, checks, and useful claim/recovery indexes must be verified on PostgreSQL, not inferred from JPA annotations or H2.

`PENDING → PROCESSING → COMPLETED` is the successful path; failures go through `RETRY_WAIT` or `FAILED`. Only PROCESSING has an active attempt pointer and lease expiry. Claim a job in a short transaction, then call the model without a database lock. Complete only when the same job and current attempt remain active and the lease is valid. Expired claims are recovered; a late response from an older attempt cannot change the job. A timeout does not prove that a provider stopped processing or billing. `SKIP LOCKED` alone is not exactly-once external delivery.

## 6. Cloud verdict and detection logging

The payload is a bounded snapshot of role, time-bucketed request counts, denial ratio, resource-count diversity, and intervals. Internal IDs stay local; evidence references use job-local input ordinals. Store a model and prompt version with each attempt. Validate verdict category, schema, cited input IDs, and validity period. Malformed or incomplete answers are unevaluated, not normal. Retry uses identical sealed features and versions.

After a committed SUSPICIOUS result, AnalysisWorker emits WARN ANOMALY_DETECTED to its dedicated detection file. Alloy ships service=zetty-uba, stream=detection to Loki. Grafana evaluates alerts using Loki. Do not create a Backend verdict receiver or Grafana PostgreSQL datasource for this milestone. Exclude detection logs from input selectors. The commit-to-log crash gap remains an explicit limitation; logging is not acknowledged durable publication.

### JPA and package conventions

Follow docs/project-structure.md and docs/worker-design.md. model/entity contains AnalysisJob, AnalysisInput, AnalysisAttempt and AnalysisJobHistory; model/dto contains transport and aggregation records. Four JpaRepository interfaces provide persistence. Use explicit Entity/Table/Id/Column mappings, protected no-arg constructors and explicit behavior methods consistent with Backend. The Worker remains a single module.

Use generated UUID IDs for jobs and attempts, EmbeddedId for input references and IDENTITY for history. Do not preassign generated IDs or assume cascade behavior. Start with scalar job references and explicit child saves in the same transaction. Use Hibernate JSON mapping for history snapshots. DDL stays manual with ddl-auto=validate when JPA is enabled; schema validation does not replace constraint tests.

Native SKIP LOCKED is permitted for PostgreSQL claims. Flush a new attempt before setting the active pointer to satisfy its immediate composite FK. Lock/check active attempt and lease on completion. No HTTP calls inside database transactions. Never hide optimistic/pessimistic concurrency requirements behind save(). No Entity implementation or database execution is implied by documentation edits.

## 7. Measurement and validation

- Cost: distinguish new security inputs, generated jobs, actual model calls, retries, known input/output tokens, unknown usage, and provider billing. Do not turn unknown usage into zero.
- Latency: separately measure Backend HTTP duration, Loki indexing delay, queue wait, model response, final decision, and eventual Backend enforcement. Report p50/p95 and timeout rate with a stated cohort.
- Detection: use a separate synthetic ground-truth table to calculate precision, recall, false positive rate, and unevaluated rate. Mocks establish code behavior, not real model quality.
- Reliability: test the real PostgreSQL constraints and rollback, duplicate `eventId`, event conflict, tail disconnect, range truncation, restart, concurrent claim, lease expiry, retry, and stale completion. State what was not tested.

## 8. Agent workflow and authorization

Use `.codex/agents/zetty-architect.toml` for a bounded plan, `codex-reviewer.toml` for independent read-only review, `java-spring-coder.toml` for assigned Java files, `postgres-expert.toml` for read-only SQL review, and `zetty-tester.toml` for targeted tests. Give each collaborator explicit file ownership and note that other workers may edit concurrently. Do not revert someone else's edits.

Plan → one plan review (at most one revision) → authorized implementation → up to three focused code reviews → relevant tests → documentation and evidence. Do not turn every style note into a blocking loop. When agents cannot run, the main session performs the steps and reports the missing independent review. Do not treat permission for documentation as permission to execute migrations, Docker, simulated attacks, paid model calls, deployment, or force pushes. Existing user authorization for a specific operation persists.
