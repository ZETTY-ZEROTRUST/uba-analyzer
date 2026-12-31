package com.zeti.uba.etl.extract;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zeti.uba.model.dto.SecurityLogEvent;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Component
public class SecurityLogExtractor {
    private final ObjectMapper mapper;

    public SecurityLogExtractor(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public record ExtractedFrame(boolean droppedEntries, List<SecurityLogEvent> events) {}

    public ExtractedFrame extract(LokiMessageQueue.Frame frame) throws JsonProcessingException {
        JsonNode root = mapper.readTree(frame.json());
        if (root == null || !root.path("streams").isArray()) {
            throw new IllegalArgumentException("Invalid Loki streams");
        }
        if (root.path("dropped_entries").size() > 0) {
            return new ExtractedFrame(true, List.of());
        }

        var events = new ArrayList<SecurityLogEvent>();
        for (JsonNode stream : root.path("streams")) {
            JsonNode values = stream.path("values");
            if (!values.isArray()) {
                throw new IllegalArgumentException("Invalid Loki stream values");
            }
            for (JsonNode value : values) {
                if (!value.isArray() || value.size() != 2
                        || !value.get(0).isTextual() || !value.get(1).isTextual()) {
                    throw new IllegalArgumentException("Invalid Loki entry");
                }
                SecurityLogEvent event = parse(value.get(1).asText(), value.get(0).asText());
                if (event != null) {
                    events.add(event);
                }
            }
        }
        return new ExtractedFrame(false, List.copyOf(events));
    }

    private SecurityLogEvent parse(String line, String timestampNanos) {
        try {
            JsonNode json = mapper.readTree(line);
            if (json == null || !json.isObject()) {
                throw new IllegalArgumentException("Expected structured security log");
            }
            String eventType = textOrNull(json.path("eventType"));
            if (eventType == null) {
                return null;
            }
            String timestamp = textOrNull(json.path("@timestamp"));
            return new SecurityLogEvent(
                    UUID.fromString(json.path("eventId").asText()),
                    uuidOrNull(json.path("request_id")),
                    uuidOrNull(json.path("auditSessionKey")),
                    timestamp == null
                            ? Instant.ofEpochSecond(0, Long.parseLong(timestampNanos))
                            : Instant.parse(timestamp),
                    eventType,
                    textOrNull(json.path("actorRole")),
                    textOrNull(json.path("actorKey")),
                    json.path("actorUserId").canConvertToLong()
                            ? json.path("actorUserId").longValue() : null,
                    textOrNull(json.path("uriPattern")),
                    json.path("status").isIntegralNumber() ? json.path("status").intValue() : null,
                    textOrNull(json.path("resourceKey")),
                    textOrNull(json.path("reason")),
                    textOrNull(json.path("outcome")),
                    textOrNull(json.path("loginKey")),
                    textOrNull(json.path("forwardedClaimKey")),
                    textOrNull(json.path("observedPeerKey")),
                    textOrNull(json.path("observedPeerIp")),
                    textOrNull(json.path("forwardedClaim"))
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
        return node.isTextual() && !node.textValue().isBlank() ? node.textValue() : null;
    }
}
