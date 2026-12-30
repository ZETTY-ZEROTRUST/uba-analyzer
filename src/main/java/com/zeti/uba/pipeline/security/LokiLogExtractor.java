package com.zeti.uba.pipeline.security;

import com.zeti.uba.model.dto.SecurityEvent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class LokiLogExtractor {
    private static final String QUERY = "{stream=\"security\"} | json | __error__=\"\"";

    private final RestClient client;
    private final ObjectMapper mapper;
    private final int limit;

    public LokiLogExtractor(RestClient.Builder builder, ObjectMapper mapper,
                                 @Value("${uba.loki-url}") String lokiUrl,
                                 @Value("${uba.query-limit}") int limit) {
        if (limit < 1 || limit > 5000) {
            throw new IllegalArgumentException("uba.query-limit must be between 1 and 5000");
        }
        this.client = builder.baseUrl(lokiUrl).build();
        this.mapper = mapper;
        this.limit = limit;
    }

    public List<SecurityEvent> fetch(Instant start, Instant end) {
        if (!start.isBefore(end)) {
            throw new IllegalArgumentException("start must precede end");
        }
        JsonNode response = client.get()
                .uri(uri -> uri.path("/loki/api/v1/query_range")
                        .queryParam("query", QUERY)
                        .queryParam("start", nanos(start))
                        .queryParam("end", nanos(end))
                        .queryParam("limit", limit)
                        .queryParam("direction", "forward")
                        .build())
                .retrieve().body(JsonNode.class);
        if (response == null || !"success".equals(response.path("status").asText())
                || !"streams".equals(response.path("data").path("resultType").asText())) {
            throw new IllegalStateException("Unexpected Loki response");
        }
        Map<UUID, SecurityEvent> deduplicated = new HashMap<>();
        int lines = 0;
        JsonNode streams = response.path("data").path("result");
        if (!streams.isArray()) {
            throw new IllegalStateException("Loki results are not streams");
        }
        for (JsonNode stream : streams) {
            for (JsonNode value : stream.path("values")) {
                lines++;
                if (!value.isArray() || value.size() != 2) {
                    throw new IllegalStateException("Invalid Loki log entry");
                }
                SecurityEvent event = parse(value.get(1).asText(), value.get(0).asText());
                if (event == null) {
                    continue;
                }
                SecurityEvent existing = deduplicated.putIfAbsent(event.eventId(), event);
                if (existing != null && !existing.equals(event)) {
                    throw new IllegalStateException("Conflicting security event ID");
                }
            }
        }
        if (lines >= limit) {
            throw new IllegalStateException("Loki query limit reached; incomplete window rejected");
        }
        List<SecurityEvent> events = new ArrayList<>(deduplicated.values());
        events.sort(Comparator.comparing(SecurityEvent::occurredAt).thenComparing(SecurityEvent::eventId));
        return events;
    }

    public SecurityEvent parse(String line, String timestampNanos) {
        try {
            JsonNode json = mapper.readTree(line);
            if (json.path("eventId").isMissingNode() || json.path("eventType").isMissingNode()) {
                return null;
            }
            return new SecurityEvent(
                    UUID.fromString(json.path("eventId").asText()),
                    uuidOrNull(json.path("request_id")),
                    uuidOrNull(json.path("auditSessionKey")),
                    Instant.ofEpochSecond(0, Long.parseLong(timestampNanos)),
                    json.path("eventType").asText(),
                    textOrNull(json.path("actorRole")),
                    textOrNull(json.path("uriPattern")),
                    json.path("status").isNumber() ? json.path("status").asInt() : null,
                    textOrNull(json.path("resourceKey")),
                    textOrNull(json.path("reason"))
            );
        } catch (Exception malformed) {
            throw new IllegalStateException("Invalid structured security log", malformed);
        }
    }

    private static UUID uuidOrNull(JsonNode node) {
        String value = textOrNull(node);
        return value == null ? null : UUID.fromString(value);
    }

    private static String textOrNull(JsonNode node) {
        return node.isMissingNode() || node.isNull() || node.asText().isBlank() ? null : node.asText();
    }

    private static String nanos(Instant value) {
        return Long.toString(Math.addExact(Math.multiplyExact(value.getEpochSecond(), 1_000_000_000L),
                value.getNano()));
    }
}
