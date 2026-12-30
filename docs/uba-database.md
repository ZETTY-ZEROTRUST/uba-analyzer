# Four-table UBA PostgreSQL design

This is the UBA portion of `backend/docs/database-design.md`, adapted for this repository. Use a dedicated logical database and account. The worker must not connect directly to the Backend business database or Redis. This is a **design target**; actual creation, migration, and validation require separate execution evidence.

| Role | Table | Meaning of one row | Principal constraint |
|---|---|---|---|
| Current | `analysis_jobs` | One session observation window and its current processing state | PK `job_id`; unique `(audit_session_key, window_start, window_end)` |
| Detail | `analysis_inputs` | One security-log event referenced by a job | PK `(job_id,event_id)`; job FK; partial uniqueness for CURRENT `event_id` |
| Detail | `analysis_attempts` | One external model-call attempt | PK `attempt_id`; job FK; unique `(job_id,attempt_no)` |
| History | `analysis_job_history` | State snapshot after job creation or a transition | PK `history_id`; job FK; append only |

Read the current state from `analysis_jobs`. Separate `analysis_inputs` and `analysis_attempts` because searchable one-to-many facts do not belong in repeated columns or serialized strings. `analysis_job_history` preserves prior state and reasons in order; never calculate current state from the latest history row. Commit a current-state transition, its detail changes, and the post-transition history snapshot in one transaction.

Successful state flow: `PENDING → PROCESSING → COMPLETED`. Failures may move through `RETRY_WAIT → PROCESSING` or end in `FAILED`. Only PROCESSING has an `active_attempt_id` and `lease_expires_at`. Apply a result only while the current active attempt matches. Inputs distinguish CURRENT from CONTEXT; set `cited=true` only for evidence the model actually referenced.

Example: session S1 produces protected-information view events E2 and E3. Create one job J1, two CURRENT input rows, and one initial history row. If attempt A1 times out, close its attempt row, set J1 to RETRY_WAIT, and append a snapshot. If A2 returns a valid answer, complete J1 and save A2's known token usage and cited evidence. A late A1 reply cannot change J1.

The history `snapshot_json` contains the then-current job state, input references, attempt state, and minimized aggregate features. It excludes email, authentication cookies, raw protected fields, and loan amounts. After Loki raw logs expire, only retained aggregates and evidence references remain explainable.

The [PlantUML ERD](architecture/uba.puml) retains the Backend drawing's roles, colors, and logical relationships. The `event_id` logical reference now points to a **Loki security event**, rather than an Elasticsearch record.

## Manual schema management

Apply [db/ddl/schema.sql](../db/ddl/schema.sql) once in an empty, dedicated UBA PostgreSQL database using pgAdmin or psql. The worker does not initialize the database on startup. Do not run this script against the Backend database. Keep the baseline current for fresh installations and apply numbered SQL changes in order to existing installations. Record the applied filenames in the deployment notes.

The baseline follows the four-table ERD. Insert the attempt before setting the active pointer, within the same transaction. Append history on every transition. Only one pending, processing or retrying job is allowed per session. Defer additional input to the next window while a sealed job is active.

## JPA mapping plan

AnalysisJob maps analysis_jobs with UUID generation; AnalysisAttempt maps analysis_attempts with UUID generation. AnalysisInput uses an EmbeddedId of jobId and eventId with equals/hashCode. AnalysisJobHistory uses IDENTITY and Hibernate JSON mapping for snapshot_json. Four JpaRepository interfaces manage the four entities. No cascades are assumed. Save all records for a transition in one service-level transaction.

Existing SQL constraints remain authoritative. Inserting a PROCESSING attempt must be flushed before updating its job active pointer. The reverse transitions must clear the pointer and lease consistently. Native SKIP LOCKED claims and guarded result completion are required even with JPA. The current SQL and live database are unchanged.
