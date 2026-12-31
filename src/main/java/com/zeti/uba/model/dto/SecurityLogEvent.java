package com.zeti.uba.model.dto;

import java.time.Instant;
import java.util.UUID;

public record SecurityLogEvent(
        UUID eventId,
        UUID requestId,
        UUID auditSessionKey,
        Instant occurredAt,
        String eventType,
        String actorRole,
        String actorKey,
        Long actorUserId,
        String uriPattern,
        Integer status,
        String resourceKey,
        String reason,
        String outcome,
        String loginKey,
        String forwardedClaimKey,
        String observedPeerKey,
        String observedPeerIp,
        String forwardedClaim
) {
    public boolean isHttpAccess() {
        return "HTTP_ACCESS".equals(eventType);
    }
}
