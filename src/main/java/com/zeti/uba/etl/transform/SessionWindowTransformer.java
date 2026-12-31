package com.zeti.uba.etl.transform;

import com.zeti.uba.model.dto.SecurityLogEvent;
import com.zeti.uba.model.dto.SessionWindowSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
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
    private static final int MAX_CONTEXT_KEYS = 512;
    private static final Duration LOGIN_CONTEXT_TTL = Duration.ofMinutes(10);

    private final Map<UUID, SessionActivityWindow> windows = new HashMap<>();
    private final Map<String, LoginContext> failedLogins = new HashMap<>();
    private final Map<UUID, LoginContext> priorFailures = new HashMap<>();

    public void accept(List<SecurityLogEvent> events, Instant receivedAt) {
        prune(receivedAt);
        for (SecurityLogEvent event : events) {
            if ("LOGIN".equals(event.eventType())) {
                recordLogin(event, receivedAt);
                continue;
            }
            if (!event.isHttpAccess() || event.auditSessionKey() == null) {
                continue;
            }
            var window = windows.get(event.auditSessionKey());
            if (window == null) {
                if (windows.size() >= MAX_OPEN_WINDOWS) {
                    throw new IllegalStateException("Open window limit reached");
                }
                LoginContext context = priorFailures.get(event.auditSessionKey());
                window = new SessionActivityWindow(event, receivedAt, context == null ? null : context.count());
                windows.put(event.auditSessionKey(), window);
            }
            window.add(event);
        }
    }

    private void recordLogin(SecurityLogEvent event, Instant receivedAt) {
        if (event.loginKey() == null) {
            return;
        }
        if ("DENIED".equals(event.outcome()) && "INVALID_CREDENTIALS".equals(event.reason())) {
            if (!failedLogins.containsKey(event.loginKey()) && failedLogins.size() >= MAX_CONTEXT_KEYS) {
                failedLogins.clear();
            }
            LoginContext prior = failedLogins.get(event.loginKey());
            failedLogins.put(event.loginKey(),
                    new LoginContext(prior == null ? 1 : prior.count() + 1, receivedAt));
        } else if ("SUCCESS".equals(event.outcome()) && event.auditSessionKey() != null) {
            LoginContext prior = failedLogins.remove(event.loginKey());
            if (prior != null) {
                if (priorFailures.size() >= MAX_CONTEXT_KEYS) {
                    priorFailures.clear();
                }
                priorFailures.put(event.auditSessionKey(), new LoginContext(prior.count(), receivedAt));
            }
        }
    }

    private void prune(Instant now) {
        Instant cutoff = now.minus(LOGIN_CONTEXT_TTL);
        failedLogins.values().removeIf(context -> context.at().isBefore(cutoff));
        priorFailures.values().removeIf(context -> context.at().isBefore(cutoff));
    }

    public List<SessionWindowSummary> closeDue(Instant cutoff) {
        prune(cutoff);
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
        failedLogins.clear();
        priorFailures.clear();
    }

    private record LoginContext(int count, Instant at) {}
}
