package com.zeti.uba.client;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
@ConditionalOnProperty(name = "uba.jev.enabled", havingValue = "true")
public class JevClient {
    private static final URI ENDPOINT = URI.create("https://api.typesafe.ai/v1/systemone");
    private static final int TIMEOUT_SECONDS = 15;
    private static final Set<String> VERDICTS =
            Set.of("SUSPICIOUS", "CONSISTENT_WITH_NORMAL", "INSUFFICIENT_EVIDENCE");

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper mapper;
    private final String apiKey;
    private final String model;
    private final ObjectNode shortQuestion;

    public JevClient(ObjectMapper mapper, @Value("${uba.jev.api-key}") String apiKey,
                     @Value("${uba.jev.model}") String model) {
        if (apiKey.isBlank() || model.isBlank()) {
            throw new IllegalArgumentException("Enabled Jev worker requires an API key and model");
        }
        this.mapper = mapper;
        this.apiKey = apiKey;
        this.model = model;
        try (var stream = JevClient.class.getResourceAsStream("/jev-short-question.json")) {
            if (stream == null) {
                throw new IllegalStateException("Missing Jev short-window question");
            }
            JsonNode question = mapper.readTree(stream);
            if (!(question instanceof ObjectNode objectQuestion)) {
                throw new IllegalStateException("Invalid Jev short-window question");
            }
            this.shortQuestion = objectQuestion;
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read Jev short-window question", failure);
        }
    }

    public Result assess(JsonNode state) throws InterruptedException {
        if (!state.isObject() || !state.path("sessions").isArray()) {
            throw new Failure("INVALID_MODEL_INPUT", false);
        }
        boolean daily = "DAILY_REVIEW".equals(state.path("evaluationType").asText());
        var sessions = state.path("sessions");
        if (sessions.isEmpty() || (!daily && sessions.size() != 1) || sessions.size() > 24) {
            throw new Failure("INVALID_MODEL_INPUT", false);
        }

        var body = mapper.createObjectNode();
        body.put("model", model);
        body.set("state", state);
        var questions = body.putObject("questions");
        var refs = new LinkedHashMap<String, String>();
        for (JsonNode session : sessions) {
            String ref = session.path("ref").asText();
            String role = session.path("role").asText();
            if (!ref.matches("[ACS][1-9][0-9]?")) {
                throw new Failure("INVALID_SESSION_REF", false);
            }
            String signal = switch (role) {
                case "ADMIN" -> "protected_access";
                case "CUSTOMER" -> "repeated_denials";
                default -> "observed_access";
            };
            String questionId = daily ? signal + "_" + ref : "verdict";
            if (refs.putIfAbsent(questionId, ref) != null) {
                throw new Failure("DUPLICATE_SESSION_REF", false);
            }
            var question = questions.putObject(questionId);
            if (daily) {
                setDailyQuestion(question, ref, signal);
            } else {
                setShortQuestion(question);
            }
        }

        var request = HttpRequest.newBuilder(ENDPOINT)
                .timeout(Duration.ofSeconds(TIMEOUT_SECONDS))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();

        var pending = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> response;
        try {
            response = pending.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException failure) {
            throw new Failure("JEV_TIMEOUT", true);
        } catch (ExecutionException failure) {
            throw new Failure("JEV_IO_ERROR", failure.getCause() instanceof IOException);
        } finally {
            if (!pending.isDone()) {
                pending.cancel(true);
            }
        }

        int status = response.statusCode();
        if (status < 200 || status >= 300) {
            throw new Failure("JEV_HTTP_" + status, status == 408 || status == 429 || status >= 500);
        }

        try {
            JsonNode root = mapper.readTree(response.body());
            if (root == null) {
                throw new Failure("JEV_INVALID_RESPONSE", false);
            }
            String actualModel = root.path("model").asText();
            JsonNode answers = root.path("answers");
            if (actualModel.isBlank() || !answers.isObject() || answers.size() != refs.size()) {
                throw new Failure("JEV_INVALID_RESPONSE", false);
            }
            Map<String, SessionVerdict> decisions = new LinkedHashMap<>();
            for (var question : refs.entrySet()) {
                JsonNode answer = answers.path(question.getKey());
                String verdict = answer.path("choice").asText();
                JsonNode confidence = answer.path("confidence");
                if (!"choice".equals(answer.path("type").asText()) || !VERDICTS.contains(verdict)
                        || !confidence.isNumber() || !Double.isFinite(confidence.doubleValue())
                        || confidence.doubleValue() < 0 || confidence.doubleValue() > 1) {
                    throw new Failure("JEV_INVALID_RESPONSE", false);
                }
                decisions.put(question.getValue(), new SessionVerdict(
                        question.getKey(), verdict, confidence.doubleValue()));
            }
            JsonNode coverage = state.path("coverage");
            boolean limited = daily && coverage.path("eligibleObservedSessions").asLong()
                    > coverage.path("includedSessions").asLong();
            String verdict = summarize(decisions, limited);
            Double confidence = daily ? null : decisions.values().iterator().next().confidence();
            Integer tokens = root.path("usage").path("input_tokens").isIntegralNumber()
                    && root.path("usage").path("input_tokens").canConvertToInt()
                    && root.path("usage").path("input_tokens").intValue() >= 0
                    ? root.path("usage").path("input_tokens").intValue() : null;
            return new Result(verdict, actualModel, confidence, tokens, Map.copyOf(decisions));
        } catch (JsonProcessingException failure) {
            throw new Failure("JEV_INVALID_JSON", false);
        }
    }

    static String summarize(Map<String, SessionVerdict> decisions, boolean limited) {
        if (decisions.values().stream().anyMatch(value -> "SUSPICIOUS".equals(value.verdict()))) {
            return "SUSPICIOUS";
        }
        return limited || decisions.values().stream()
                .anyMatch(value -> "INSUFFICIENT_EVIDENCE".equals(value.verdict()))
                ? "INSUFFICIENT_EVIDENCE" : "CONSISTENT_WITH_NORMAL";
    }

    private static void setDailyQuestion(com.fasterxml.jackson.databind.node.ObjectNode question,
                                         String ref, String signal) {
        question.put("type", "choice");
        question.put("instructions", """
                Evaluate only session %s in the supplied daily state. Repeated high-volume
                windows, repeated loan-detail 404 responses, and repeated ADMIN protected-detail
                reads can each warrant human security review. A high request count is itself a
                review signal, even if all responses were 2xx or only one resource was visited.
                A changed client-supplied forwarded claim is a header-manipulation signal, not
                proof that the actual source IP changed. Distinct observed peers may indicate
                a source change only when the network path preserves those addresses.
                Do not infer ownership, exfiltration, or compromise. Missing and partial
                observations are unknown, not zero.
                """.formatted(ref));
        var criteria = question.putObject("criteria");
        criteria.put("CONSISTENT_WITH_NORMAL", "The supplied observations support routine use.");
        criteria.put("SUSPICIOUS", "The supplied concentration or recurrence warrants human security review.");
        criteria.put("INSUFFICIENT_EVIDENCE", "The supplied observations cannot support either interpretation.");
    }

    private void setShortQuestion(ObjectNode question) {
        question.setAll(shortQuestion.deepCopy());
    }

    @jakarta.annotation.PreDestroy
    void close() {
        http.shutdownNow();
    }

    public record SessionVerdict(String questionId, String verdict, double confidence) {}

    public record Result(String verdict, String model, Double confidence, Integer inputTokens,
                         Map<String, SessionVerdict> sessionVerdicts) {}

    public static final class Failure extends RuntimeException {
        private final boolean retryable;

        Failure(String code, boolean retryable) {
            super(code);
            this.retryable = retryable;
        }

        public boolean retryable() {
            return retryable;
        }
    }
}
