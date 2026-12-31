package com.zeti.uba.worker;

import com.fasterxml.jackson.databind.JsonNode;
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
    private static final Logger DETECTION_LOG = LoggerFactory.getLogger("zetty.uba.detection");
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
                LOG.atInfo()
                        .addKeyValue("jobId", claim.jobId().toString())
                        .addKeyValue("jobKind", claim.jobKind())
                        .addKeyValue("verdict", result.verdict())
                        .addKeyValue("model", result.model())
                        .log("UBA decision committed");
                for (var entry : result.sessionVerdicts().entrySet()) {
                    if (!"SUSPICIOUS".equals(entry.getValue().verdict())) {
                        continue;
                    }
                    String sessionRef = entry.getKey();
                    JsonNode reference = claim.localReferences().path(sessionRef);
                    DETECTION_LOG.atWarn()
                            .addKeyValue("alertSchemaVersion", "2")
                            .addKeyValue("eventType", "ANOMALY_DETECTED")
                            .addKeyValue("jobId", claim.jobId().toString())
                            .addKeyValue("jobKind", claim.jobKind())
                            .addKeyValue("sessionRef", sessionRef)
                            .addKeyValue("verdict", entry.getValue().verdict())
                            .addKeyValue("model", result.model())
                            .addKeyValue("userId", value(reference, "userId"))
                            .addKeyValue("auditSessionKey", value(reference, "auditSessionKey"))
                            .addKeyValue("observedPeerIp", firstAvailable(reference,
                                    "observedPeerIpLast", "observedPeerIpSample"))
                            .addKeyValue("forwardedClaimSample", firstAvailable(reference,
                                    "forwardedClaimLast", "forwardedClaimSample"))
                            .log("A session requires security review");
                }
            } else {
                LOG.warn("UBA discarded an expired decision: jobId={}", claim.jobId());
            }
        } catch (InterruptedException shutdown) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException failure) {
            LOG.error("UBA analysis cycle failed ({})", failure.getClass().getSimpleName());
        }
    }

    private static String value(JsonNode reference, String key) {
        JsonNode node = reference.path(key);
        return node.isNull() || node.isMissingNode() || node.asText().isBlank()
                ? "unavailable" : node.asText();
    }

    private static String firstAvailable(JsonNode reference, String first, String second) {
        String value = value(reference, first);
        return "unavailable".equals(value) ? value(reference, second) : value;
    }

    @PreDestroy
    void stop() {
        workers.shutdownNow();
    }
}
