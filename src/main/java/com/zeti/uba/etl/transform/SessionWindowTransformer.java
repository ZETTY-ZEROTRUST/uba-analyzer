package com.zeti.uba.etl.transform;

import com.zeti.uba.model.dto.SecurityLogEvent;
import com.zeti.uba.model.dto.SessionWindowSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class SessionWindowTransformer {
    private static final Logger LOG = LoggerFactory.getLogger(SessionWindowTransformer.class);
    private static final int MAX_OPEN_WINDOWS = 512;

    private final Map<UUID, SessionActivityWindow> windows = new HashMap<>();

    public void accept(List<SecurityLogEvent> events, Instant receivedAt) {
        for (SecurityLogEvent event : events) {
            if (!event.isHttpAccess() || event.auditSessionKey() == null) {
                continue;
            }
            var window = windows.get(event.auditSessionKey());
            if (window == null) {
                if (windows.size() >= MAX_OPEN_WINDOWS) {
                    throw new IllegalStateException("Open window limit reached");
                }
                window = new SessionActivityWindow(event, receivedAt);
                windows.put(event.auditSessionKey(), window);
            }
            window.add(event);
        }
    }

    public List<SessionWindowSummary> closeDue(Instant cutoff) {
        var closed = new ArrayList<SessionWindowSummary>();
        var iterator = windows.values().iterator();
        while (iterator.hasNext()) {
            var window = iterator.next();
            if (!window.closesAt().isAfter(cutoff)) {
                if (window.incomplete()) {
                    LOG.warn("UBA incomplete window discarded");
                } else {
                    closed.add(window.summarize());
                }
                iterator.remove();
            }
        }
        return closed;
    }

    public void discardOpenWindows() {
        windows.clear();
    }
}
