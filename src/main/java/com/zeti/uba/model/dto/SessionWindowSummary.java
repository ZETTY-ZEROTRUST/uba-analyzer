package com.zeti.uba.model.dto;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public record SessionWindowSummary(
        UUID auditSessionKey,
        String actorKey,
        String role,
        Instant openedAt,
        Instant closesAt,
        Set<UUID> eventIds,
        int notFoundCount,
        int protectedDataAccessRequestCount,
        int protectedDataAccessSuccessCount,
        int distinctResourceCount
) {
    public SessionWindowSummary {
        eventIds = Set.copyOf(eventIds);
    }

    public int requestCount() {
        return eventIds.size();
    }
}
