package com.zeti.uba.model.dto;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public record SessionWindowSummary(
        UUID auditSessionKey,
        String actorKey,
        Long actorUserId,
        String role,
        Instant openedAt,
        Instant closesAt,
        Set<UUID> eventIds,
        int notFoundCount,
        int protectedDataAccessRequestCount,
        int protectedDataAccessSuccessCount,
        int distinctResourceCount,
        int detailRequestCount,
        int detailSuccessCount,
        int detailNotFoundCount,
        int detailDistinctResourceCount,
        int protectedDistinctResourceCount,
        Integer precedingLoginFailureCount,
        Integer distinctForwardedClaimCount,
        Integer distinctObservedPeerCount,
        boolean metricsTruncated,
        String observedPeerIpFirst,
        String observedPeerIpLast,
        String forwardedClaimFirst,
        String forwardedClaimLast
) {
    public SessionWindowSummary {
        eventIds = Set.copyOf(eventIds);
    }

    public int requestCount() {
        return eventIds.size();
    }
}
