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
        String uriPattern,
        Integer status,
        String resourceKey,
        String reason
) {
    public boolean isHttpAccess() {
        return "HTTP_ACCESS".equals(eventType);
    }
}
