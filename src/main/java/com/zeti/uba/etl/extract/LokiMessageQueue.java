package com.zeti.uba.etl.extract;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;

@Component
public class LokiMessageQueue {
    // Bound queued text to about 16 Mi characters even during a burst.
    static final int MAX_MESSAGE_CHARS = 2 * 1024 * 1024;
    private static final int MAX_FRAMES = 8;

    public record Frame(String json, Instant receivedAt) {}
    public record Batch(List<Frame> frames, boolean lost, Instant drainedAt) {}

    private final ArrayDeque<Frame> frames = new ArrayDeque<>();
    private boolean lost;

    synchronized void offer(String json) {
        if (frames.size() >= MAX_FRAMES || json.length() > MAX_MESSAGE_CHARS) {
            markLoss();
            return;
        }
        frames.addLast(new Frame(json, Instant.now()));
    }

    synchronized void markLoss() {
        lost = true;
        frames.clear();
    }

    public synchronized Batch drain() {
        var batch = new Batch(List.copyOf(frames), lost, Instant.now());
        frames.clear();
        lost = false;
        return batch;
    }
}
