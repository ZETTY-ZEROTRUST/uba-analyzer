# Three-table UBA PostgreSQL design

| Role | Table | Content |
|---|---|---|
| Current | `analysis_jobs` | UUID job ID, current status and verdict, sealed input, attempt count, retry time, lease expiry and lifecycle timestamps |
| Detail | `analysis_inputs` | Composite key `(job_id, event_id)`, audit_session_key, CURRENT or CONTEXT role, and cited flag |
| History | `analysis_job_history` | Identity key, job reference, transition type, schema version, state snapshot, actor, timestamp and optional reason |

AnalysisJobLoader commits the initial job, evidence references and CREATED history in one transaction. The partial unique index on CURRENT event IDs applies across jobs. A failed transaction rolls back the window; the current loader does not reaggregate mixed duplicate windows.

input_snapshot holds the sealed model input and internal mappings. snapshot_json records the state after a transition. Daily aggregation is designed to read the former once per source job; the latter is an audit trail for claims, retries and results. Store current state in analysis_jobs.

A processing claim increments attempt_count and sets lease_expires_at. A completion must match the active attempt number and be within its lease. Retry updates retry_at and clears the lease. Completed and failed jobs record finished_at. The verdict and resulting history commit together.

Apply db/ddl/schema.sql manually in an empty, dedicated UBA database. JPA startup schema validation does not apply migrations. Backend databases and Redis are outside the worker boundary.
