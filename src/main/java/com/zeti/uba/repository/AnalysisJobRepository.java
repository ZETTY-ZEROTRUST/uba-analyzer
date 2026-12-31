package com.zeti.uba.repository;

import com.zeti.uba.model.entity.AnalysisJob;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface AnalysisJobRepository extends JpaRepository<AnalysisJob, UUID> {

    @Query(value = """
            SELECT * FROM public.analysis_jobs
            WHERE (status = 'PENDING' OR (status = 'RETRY_WAIT' AND retry_at <= CURRENT_TIMESTAMP))
              AND input_snapshot ->> 'jobKind' IN ('SHORT_WINDOW', 'DAILY_REVIEW')
            ORDER BY COALESCE(retry_at, created_at), job_id
            LIMIT 1 FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<AnalysisJob> lockReady();

    @Query(value = """
            SELECT * FROM public.analysis_jobs
            WHERE status = 'PROCESSING' AND lease_expires_at <= CURRENT_TIMESTAMP
              AND input_snapshot ->> 'jobKind' IN ('SHORT_WINDOW', 'DAILY_REVIEW')
            ORDER BY lease_expires_at, job_id
            LIMIT 1 FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<AnalysisJob> lockExpired();

    @Query(value = """
            SELECT EXISTS (
                SELECT 1 FROM public.analysis_jobs
                WHERE input_snapshot ->> 'jobKind' = 'DAILY_REVIEW'
                  AND input_snapshot ->> 'observationDate' = :date
            )
            """, nativeQuery = true)
    boolean existsDailyReview(@Param("date") String date);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select job from AnalysisJob job where job.jobId = :id")
    Optional<AnalysisJob> lockById(@Param("id") UUID id);
}
