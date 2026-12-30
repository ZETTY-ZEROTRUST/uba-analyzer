package com.zeti.uba.worker;

import com.zeti.uba.client.JevClient;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(name = "uba.jev.enabled", havingValue = "true")
class AnalysisWorker {
    private static final Logger LOG = LoggerFactory.getLogger(AnalysisWorker.class);
    private final AnalysisJobExecutionService execution;
    private final JevClient client;
    private final int parallelism;
    private final ScheduledExecutorService workers;

    AnalysisWorker(AnalysisJobExecutionService execution, JevClient client,
                   @Value("${uba.jev.parallelism}") int parallelism) {
        if (parallelism < 1 || parallelism > 16) {
            throw new IllegalArgumentException("uba.jev.parallelism must be between 1 and 16");
        }
        this.execution = execution;
        this.client = client;
        this.parallelism = parallelism;
        workers = Executors.newScheduledThreadPool(parallelism,
                Thread.ofPlatform().name("uba-jev-worker-", 1).factory());
    }

    @PostConstruct
    void start() {
        for (int slot = 0; slot < parallelism; slot++) {
            workers.scheduleWithFixedDelay(this::runOnce, 0, 200, TimeUnit.MILLISECONDS);
        }
    }

    private void runOnce() {
        try {
            var candidate = execution.claim();
            if (candidate.isEmpty()) {
                return;
            }
            var claim = candidate.get();
            JevClient.Result result;
            try {
                result = client.assess(claim.modelPayload());
            } catch (JevClient.Failure failure) {
                execution.fail(claim, failure.getMessage(), failure.retryable());
                return;
            }
            if (execution.complete(claim, result)) {
                LOG.info("UBA decision committed: jobId={}, verdict={}, model={}",
                        claim.jobId(), result.verdict(), result.model());
            } else {
                LOG.warn("UBA discarded an expired decision: jobId={}", claim.jobId());
            }
        } catch (InterruptedException shutdown) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException failure) {
            LOG.error("UBA analysis cycle failed ({})", failure.getClass().getSimpleName());
        }
    }

    @PreDestroy
    void stop() {
        workers.shutdownNow();
    }
}
