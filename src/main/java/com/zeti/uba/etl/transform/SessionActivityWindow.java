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
    private static final String CUSTOMER_DETAIL =
            "/api/v1.0/loan-applications/{applicationPublicId}";
    private static final String PROTECTED_DETAILS =
            "/api/v1.0/admin/loan-applications/{applicationPublicId}/protected-details";

    private final UUID sessionKey;
    private final String actorKey;
    private final Long actorUserId;
    private final String role;
    private final Instant openedAt;
    private final Instant closesAt;
    private final Integer precedingLoginFailureCount;
    private final Set<UUID> eventIds = new HashSet<>();
    private final Set<String> resourceKeys = new HashSet<>();
    private final Set<String> detailResourceKeys = new HashSet<>();
    private final Set<String> protectedResourceKeys = new HashSet<>();
    private final Set<String> forwardedClaimKeys = new HashSet<>();
    private final Set<String> observedPeerKeys = new HashSet<>();
    private int notFoundCount;
    private int detailRequestCount;
    private int detailSuccessCount;
    private int detailNotFoundCount;
    private int protectedDataAccessRequestCount;
    private int protectedDataAccessSuccessCount;
    private boolean incomplete;
    private boolean metricsTruncated;
    private String observedPeerIpFirst;
    private String observedPeerIpLast;
    private String forwardedClaimFirst;
    private String forwardedClaimLast;

    SessionActivityWindow(SecurityLogEvent first, Instant receivedAt, Integer precedingLoginFailureCount) {
        sessionKey = first.auditSessionKey();
        actorKey = first.actorKey();
        actorUserId = first.actorUserId();
        role = first.actorRole();
        openedAt = receivedAt;
        closesAt = receivedAt.plusSeconds(5);
        this.precedingLoginFailureCount = precedingLoginFailureCount;
    }

    void add(SecurityLogEvent event) {
        if (incomplete || eventIds.contains(event.eventId())) {
            return;
        }
        if (!Objects.equals(actorKey, event.actorKey())
                || !Objects.equals(actorUserId, event.actorUserId())
                || !Objects.equals(role, event.actorRole())) {
            incomplete = true;
            return;
        }
        if (eventIds.size() >= MAX_EVENTS) {
            metricsTruncated = true;
            return;
        }
        eventIds.add(event.eventId());
        if (Integer.valueOf(404).equals(event.status())) {
            notFoundCount++;
        }
        if (event.resourceKey() != null) {
            resourceKeys.add(event.resourceKey());
        }
        if (event.forwardedClaimKey() != null) {
            forwardedClaimKeys.add(event.forwardedClaimKey());
        }
        if (event.observedPeerKey() != null) {
            observedPeerKeys.add(event.observedPeerKey());
        }
        if (event.observedPeerIp() != null) {
            if (observedPeerIpFirst == null) observedPeerIpFirst = event.observedPeerIp();
            observedPeerIpLast = event.observedPeerIp();
        }
        if (event.forwardedClaim() != null) {
            if (forwardedClaimFirst == null) forwardedClaimFirst = event.forwardedClaim();
            forwardedClaimLast = event.forwardedClaim();
        }
        if (CUSTOMER_DETAIL.equals(event.uriPattern())) {
            detailRequestCount++;
            if (isSuccess(event.status())) {
                detailSuccessCount++;
            }
            if (Integer.valueOf(404).equals(event.status())) {
                detailNotFoundCount++;
            }
            if (event.resourceKey() != null) {
                detailResourceKeys.add(event.resourceKey());
            }
        }
        if (PROTECTED_DETAILS.equals(event.uriPattern())) {
            protectedDataAccessRequestCount++;
            if (isSuccess(event.status())) {
                protectedDataAccessSuccessCount++;
            }
            if (event.resourceKey() != null) {
                protectedResourceKeys.add(event.resourceKey());
            }
        }
    }

    private static boolean isSuccess(Integer status) {
        return status != null && status >= 200 && status < 300;
    }

    Instant closesAt() {
        return closesAt;
    }

    boolean incomplete() {
        return incomplete;
    }

    SessionWindowSummary summarize() {
        return new SessionWindowSummary(sessionKey, actorKey, actorUserId, role, openedAt, closesAt, Set.copyOf(eventIds),
                notFoundCount, protectedDataAccessRequestCount, protectedDataAccessSuccessCount,
                resourceKeys.size(), detailRequestCount, detailSuccessCount, detailNotFoundCount,
                detailResourceKeys.size(), protectedResourceKeys.size(), precedingLoginFailureCount,
                forwardedClaimKeys.isEmpty() ? null : forwardedClaimKeys.size(),
                observedPeerKeys.isEmpty() ? null : observedPeerKeys.size(), metricsTruncated,
                observedPeerIpFirst, observedPeerIpLast, forwardedClaimFirst, forwardedClaimLast);
    }
}
