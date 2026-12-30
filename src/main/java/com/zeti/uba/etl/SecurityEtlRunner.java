package com.zeti.uba.etl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.zeti.uba.etl.extract.LokiMessageQueue;
import com.zeti.uba.etl.extract.SecurityLogExtractor;
import com.zeti.uba.etl.load.AnalysisJobLoader;
import com.zeti.uba.etl.transform.SessionWindowTransformer;
import com.zeti.uba.model.dto.SessionWindowSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

import java.util.ArrayList;
import java.util.UUID;

@Component
class SecurityEtlRunner {
    private static final Logger LOG = LoggerFactory.getLogger(SecurityEtlRunner.class);

    private final LokiMessageQueue queue;
    private final SecurityLogExtractor extractor;
    private final SessionWindowTransformer transformer;
    private final AnalysisJobLoader loader;

    SecurityEtlRunner(LokiMessageQueue queue, SecurityLogExtractor extractor,
                      SessionWindowTransformer transformer, AnalysisJobLoader loader) {
        this.queue = queue;
        this.extractor = extractor;
        this.transformer = transformer;
        this.loader = loader;
    }

    @Scheduled(fixedDelayString = "${uba.collector-tick-ms:200}")
    void run() {
        var batch = queue.drain();
        var closed = new ArrayList<SessionWindowSummary>();
        if (batch.lost()) {
            transformer.discardOpenWindows();
            LOG.warn("Loki messages lost; open windows discarded");
        }

        try {
            for (var frame : batch.frames()) {
                var extracted = extractor.extract(frame);
                if (extracted.droppedEntries()) {
                    transformer.discardOpenWindows();
                    closed.clear();
                    LOG.warn("Loki tail dropped entries; windows discarded");
                    continue;
                }
                closed.addAll(transformer.closeDue(frame.receivedAt()));
                transformer.accept(extracted.events(), frame.receivedAt());
            }
            closed.addAll(transformer.closeDue(batch.drainedAt()));
        } catch (JsonProcessingException | RuntimeException failure) {
            transformer.discardOpenWindows();
            LOG.warn("Loki tail batch rejected; open windows discarded ({})",
                    failure.getClass().getSimpleName());
            return;
        }

        for (var summary : closed) {
            try {
                UUID jobId = loader.save(summary);
                LOG.info("UBA job saved: jobId={}, inputs={}", jobId, summary.requestCount());
            } catch (DataAccessException | TransactionException failure) {
                LOG.error("UBA window persistence failed; window discarded ({}), inputs={}",
                        failure.getClass().getSimpleName(), summary.requestCount());
            }
        }
    }
}
