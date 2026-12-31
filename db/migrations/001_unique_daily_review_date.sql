-- Apply to an existing UBA database before enabling daily review.
BEGIN;

CREATE UNIQUE INDEX IF NOT EXISTS uq_analysis_jobs_daily_date
    ON public.analysis_jobs ((input_snapshot ->> 'observationDate'))
    WHERE input_snapshot ->> 'jobKind' = 'DAILY_REVIEW';

COMMIT;
