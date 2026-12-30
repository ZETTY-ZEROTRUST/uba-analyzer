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

## 3. ETL, state, and model boundaries

Use [package structure](../../docs/project-structure.md), [worker flow](../../docs/worker-design.md), and [database design](../../docs/uba-database.md) as the maintained implementation references. Preserve the Extract, Transform, and Load package boundaries. Keep bounded WebSocket ingestion separate from the bounded Jev executor. Reconnect without backfill in the current scope.

Commit the initial job, evidence references, and history together. Keep claim and completion transactions short. Accept a result only for the current attempt number and a valid lease. Send only the sealed modelPayload to TypeSafe Jev. Daily jobs and dedicated WARN delivery remain planned.

## 7. Measurement and validation

- Cost: distinguish new security inputs, generated jobs, actual model calls, retries, known input/output tokens, unknown usage, and provider billing. Do not turn unknown usage into zero.
- Latency: separately measure Backend HTTP duration, Loki indexing delay, queue wait, model response, final decision, and eventual Backend enforcement. Report p50/p95 and timeout rate with a stated cohort.
- Detection: use a separate synthetic ground-truth table to calculate precision, recall, false positive rate, and unevaluated rate. Mocks establish code behavior, not real model quality.
- Reliability: test the real PostgreSQL constraints and rollback, duplicate `eventId`, event conflict, tail disconnect, range truncation, restart, concurrent claim, lease expiry, retry, and stale completion. State what was not tested.

## 8. Agent workflow and authorization

Use `.codex/agents/zetty-architect.toml` for a bounded plan, `codex-reviewer.toml` for independent read-only review, `java-spring-coder.toml` for assigned Java files, `postgres-expert.toml` for read-only SQL review, and `zetty-tester.toml` for targeted tests. Give each collaborator explicit file ownership and note that other workers may edit concurrently. Do not revert someone else's edits.

Plan → one plan review (at most one revision) → authorized implementation → up to three focused code reviews → relevant tests → documentation and evidence. Do not turn every style note into a blocking loop. When agents cannot run, the main session performs the steps and reports the missing independent review. Do not treat permission for documentation as permission to execute migrations, Docker, simulated attacks, paid model calls, deployment, or force pushes. Existing user authorization for a specific operation persists.
