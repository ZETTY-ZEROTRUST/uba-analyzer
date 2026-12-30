package com.zeti.uba.etl.transform;

import com.zeti.uba.model.dto.SecurityLogEvent;
import com.zeti.uba.model.dto.SessionWindowSummary;

import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

final class SessionActivityWindow {
    private static final int MAX_EVENTS = 128;
    private static final String PROTECTED_DETAILS =
            "/api/v1.0/admin/loan-applications/{applicationPublicId}/protected-details";

    private final UUID sessionKey;
    private final String actorKey;
    private final String role;
    private final Instant openedAt;
    private final Instant closesAt;
    private final Set<UUID> eventIds = new HashSet<>();
    private final Set<String> resourceKeys = new HashSet<>();
    private int notFoundCount;
    private int protectedDataAccessRequestCount;
    private int protectedDataAccessSuccessCount;
    private boolean incomplete;

    SessionActivityWindow(SecurityLogEvent first, Instant receivedAt) {
        sessionKey = first.auditSessionKey();
        actorKey = first.actorKey();
        role = first.actorRole();
        openedAt = receivedAt;
        closesAt = receivedAt.plusSeconds(5);
    }

    void add(SecurityLogEvent event) {
        if (incomplete || eventIds.contains(event.eventId())) {
            return;
        }
        if (eventIds.size() >= MAX_EVENTS || !Objects.equals(actorKey, event.actorKey())
                || !Objects.equals(role, event.actorRole())) {
            incomplete = true;
            return;
        }
        eventIds.add(event.eventId());
        if (Integer.valueOf(404).equals(event.status())) {
            notFoundCount++;
        }
        if (event.resourceKey() != null) {
            resourceKeys.add(event.resourceKey());
        }
        if (PROTECTED_DETAILS.equals(event.uriPattern())) {
            protectedDataAccessRequestCount++;
            if (event.status() != null && event.status() >= 200 && event.status() < 300) {
                protectedDataAccessSuccessCount++;
            }
        }
    }

    Instant closesAt() {
        return closesAt;
    }

    boolean incomplete() {
        return incomplete;
    }

    SessionWindowSummary summarize() {
        return new SessionWindowSummary(sessionKey, actorKey, role, openedAt, closesAt, Set.copyOf(eventIds),
                notFoundCount, protectedDataAccessRequestCount,
                protectedDataAccessSuccessCount, resourceKeys.size());
    }

}
