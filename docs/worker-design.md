# Loki ingestion and asynchronous UBA worker

This design adapts the separate Java worker, four-table UBA database, session analysis, asynchronous cloud call, retry, and measurement decisions in `backend/docs/monitoring-design.md` to the current Alloy/Loki runtime. That document's Filebeat, Elasticsearch, and Python material is historical. See the [README](../README.md) for actual implementation status.

## Ingestion boundary

The flow is `Backend → zetty-security.log → Alloy → Loki → UBA Worker`. Loki `/loki/api/v1/tail` supplies a WebSocket stream for timely observation. `/loki/api/v1/query_range` supplies startup lookback, reconnect recovery, and periodic reconciliation. The [official Loki HTTP API documentation](https://grafana.com/docs/loki/latest/reference/loki-http-api/) describes the tail endpoint's initial historical data as best effort, so tailing alone cannot prove lossless collection. Deduplicate overlapping reads by `eventId`. Record a gap beyond Loki retention as unrecoverable.

Read only `stream="security"` for behavioral inputs and validate JSON fields, timestamps, and UUIDs. A query hitting `limit` or a tail response reporting `dropped_entries` is incomplete; trigger reconciliation and operational visibility. Keep occurrence time, Loki index time, and collection time distinct. Split high-volume intervals into bounded time ranges. Never send the full raw log batch to a model.

## Creating analysis jobs

Initial experiment assumptions: collect and reconcile near one-second intervals; merge new input for a **fixed five seconds** after first collection; use five minutes of prior context; allow at most three concurrent model calls; use a 15-second call timeout, a 30-second claim lease, and one initial call plus at most two retries. These are test parameters, not measured service levels or attack thresholds.

1. Events without `auditSessionKey` remain unauthenticated observations. Never group them under one invented session. A successful login event introduces a key for later requests.
2. Count only `HTTP_ACCESS` as requests. Events with the same `request_id` explain outcome or reason; `eventId` identifies individual log records.
3. For a newly observed session, commit one `PENDING` job, the first `analysis_inputs` row, and the initial `analysis_job_history` row atomically. Fix `window_end = first_collection_time + 5 seconds` and `window_start = first_collection_time - 5 minutes`. Later arrivals do not extend the deadline. Permit one open job per session.
4. At the deadline, seal `CURRENT` input and earlier `CONTEXT`. Calculate time-bucketed counts, route counts, denial ratio, distinct pseudonymous-target **counts**, and intervals. Freeze inputs and features before the first model call. A retry uses the same job, payload, model version, and prompt version. Put late arrivals into a later eligible window or count them as late.
5. Features describe observations; code does not assign a handwritten risk score or suspicion threshold. The cloud model may return a supported suspicious or normal interpretation, or insufficient evidence. Validate schema, cited inputs, and validity period. Failed or missing output stays unevaluated.

## Claiming and calling the provider

Select `PENDING` and `RETRY_WAIT` jobs in `next_attempt_at, job_id` order. Claim with `FOR UPDATE SKIP LOCKED` in a short PostgreSQL transaction. Commit the PROCESSING attempt row, active attempt pointer, lease, and history before the HTTP call. Hold no database lock while waiting for the provider.

Before applying a reply, recheck job ID, active attempt ID, PROCESSING status, and an unexpired lease. A late reply from an older attempt cannot overwrite the current result. A timeout does not guarantee that the provider stopped processing or billing. Within the retry budget, schedule example waits of five and ten seconds; recover expired leases after restart. A partial unique index allows only one PROCESSING attempt per job. `SKIP LOCKED` alone does not guarantee exactly-once external calls.

UBA does not modify the Backend business database or Redis. Whether a verdict reaches Backend and blocks a **later** protected request is a separate integration test. A response already returned to a client cannot be withdrawn.

## Cost, latency, and detection measurements

- **Cost:** distinguish newly ingested events, created jobs, actual model calls, and retries. Save known input/output tokens per attempt and count unknown usage separately.
- **Latency:** measure Backend HTTP time, Loki indexing delay, queue wait, model response time, and final verdict time separately; report p50/p95 and timeout rates.
- **Detection:** keep synthetic ground truth outside the worker. Compare precision, recall, false-positive rate, and unevaluated rate against matched normal controls with similar routes, volume, and denials.
- **Enforcement:** only after Backend integration, measure time from first suspicious action to later access rejection, successful protected requests in that interval, and preservation of unrelated normal sessions.

The fourth IP-change scenario remains unevaluated while the original client IP is unavailable. Do not place cookies, tokens, email addresses, original application IDs, financial or protected values, or scenario answers in model prompts or operational logs.
