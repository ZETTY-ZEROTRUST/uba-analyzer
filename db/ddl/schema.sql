-- Apply manually to an empty UBA database.
BEGIN;

CREATE TABLE public.analysis_jobs (
    job_id uuid PRIMARY KEY,
    status varchar(30) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'PROCESSING', 'RETRY_WAIT', 'COMPLETED', 'FAILED')),
    verdict varchar(30),
    input_snapshot jsonb NOT NULL CHECK (jsonb_typeof(input_snapshot) = 'object'),
    attempt_count integer NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    retry_at timestamptz,
    lease_expires_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    CHECK ((status = 'COMPLETED') = (verdict IS NOT NULL)),
    CHECK ((status = 'RETRY_WAIT') = (retry_at IS NOT NULL)),
    CHECK ((status = 'PROCESSING') = (lease_expires_at IS NOT NULL)),
    CHECK ((status IN ('COMPLETED', 'FAILED')) = (finished_at IS NOT NULL))
);

CREATE TABLE public.analysis_inputs (
    job_id uuid NOT NULL REFERENCES public.analysis_jobs (job_id),
    event_id uuid NOT NULL,
    audit_session_key uuid,
    input_role varchar(30) NOT NULL CHECK (input_role IN ('CURRENT', 'CONTEXT')),
    cited boolean NOT NULL DEFAULT false,
    PRIMARY KEY (job_id, event_id),
    CHECK (input_role <> 'CURRENT' OR audit_session_key IS NOT NULL)
);

CREATE UNIQUE INDEX uq_analysis_inputs_current_event
    ON public.analysis_inputs (event_id) WHERE input_role = 'CURRENT';

CREATE TABLE public.analysis_job_history (
    history_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    job_id uuid NOT NULL REFERENCES public.analysis_jobs (job_id),
    event_type varchar(50) NOT NULL,
    schema_version integer NOT NULL CHECK (schema_version > 0),
    snapshot_json jsonb NOT NULL CHECK (jsonb_typeof(snapshot_json) = 'object'),
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by varchar(100) NOT NULL,
    change_reason varchar(255)
);

CREATE INDEX ix_analysis_jobs_pending
    ON public.analysis_jobs (created_at, job_id) WHERE status = 'PENDING';
CREATE INDEX ix_analysis_jobs_retry
    ON public.analysis_jobs (retry_at, job_id) WHERE status = 'RETRY_WAIT';
CREATE INDEX ix_analysis_jobs_expired_lease
    ON public.analysis_jobs (lease_expires_at, job_id) WHERE status = 'PROCESSING';
CREATE INDEX ix_analysis_job_history_job_time
    ON public.analysis_job_history (job_id, created_at, history_id);

CREATE UNIQUE INDEX IF NOT EXISTS uq_analysis_jobs_daily_date
    ON public.analysis_jobs ((input_snapshot ->> 'observationDate'))
    WHERE input_snapshot ->> 'jobKind' = 'DAILY_REVIEW';

COMMIT;
