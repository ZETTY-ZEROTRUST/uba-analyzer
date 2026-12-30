package com.zeti.uba.client;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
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

    public JevClient(ObjectMapper mapper, @Value("${uba.jev.api-key}") String apiKey,
                     @Value("${uba.jev.model}") String model) {
        if (apiKey.isBlank() || model.isBlank()) {
            throw new IllegalArgumentException("Enabled Jev worker requires an API key and model");
        }
        this.mapper = mapper;
        this.apiKey = apiKey;
        this.model = model;
    }

    public Result assess(JsonNode state) throws InterruptedException {
        if (!state.isObject() || !state.path("sessions").isArray()
                || state.path("sessions").size() != 1) {
            throw new Failure("INVALID_SHORT_WINDOW_INPUT", false);
        }

        var body = mapper.createObjectNode();
        body.put("model", model);
        body.set("state", state);
        var question = body.putObject("questions").putObject("verdict");
        question.put("type", "choice");
        question.put("instructions", """
                Assess the observed behavior of the single authenticated session in this short window.
                Use only the supplied role, counts, and distinct-resource observations.
                Consider whether the indicators reinforce one another, such as repeated 404 responses
                across several resources or concentrated protected-data requests across several resources.
                An HTTP 404 does not establish ownership. An HTTP 2xx indicates a successful server
                response and does not establish disclosure. Role, request volume, or successful
                responses alone do not establish suspicious behavior.
                If a signal is absent from the input, treat it as unknown. Do not infer login
                failures, IP changes, request order, or earlier activity from these aggregates.
                If the observed behavior could reasonably be either routine or suspicious,
                choose INSUFFICIENT_EVIDENCE.
                """);
        var criteria = question.putObject("criteria");
        criteria.put("CONSISTENT_WITH_NORMAL", """
                The observed combination of role, request outcomes, and resource counts is
                consistent with routine use. Select this only when the observations support
                that interpretation, rather than simply lacking a suspicious indicator.
                """);
        criteria.put("SUSPICIOUS", """
                A concrete pattern supported by the supplied observations warrants human security
                review, such as repeated failed requests across several resources or concentrated
                protected-data access accompanied by additional concerning evidence.
                """);
        criteria.put("INSUFFICIENT_EVIDENCE", """
                The window is too sparse or ambiguous, or lacks the context needed to distinguish
                routine use from behavior that warrants security review.
                """);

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
            JsonNode answer = root.path("answers").path("verdict");
            String verdict = answer.path("choice").asText();
            String actualModel = root.path("model").asText();
            JsonNode confidence = answer.path("confidence");
            if (!"choice".equals(answer.path("type").asText()) || !VERDICTS.contains(verdict)
                    || actualModel.isBlank() || !confidence.isNumber()
                    || !Double.isFinite(confidence.doubleValue())
                    || confidence.doubleValue() < 0 || confidence.doubleValue() > 1) {
                throw new Failure("JEV_INVALID_RESPONSE", false);
            }
            Integer tokens = root.path("usage").path("input_tokens").isIntegralNumber()
                    && root.path("usage").path("input_tokens").canConvertToInt()
                    && root.path("usage").path("input_tokens").intValue() >= 0
                    ? root.path("usage").path("input_tokens").intValue() : null;
            return new Result(verdict, actualModel, confidence.doubleValue(), tokens);
        } catch (JsonProcessingException failure) {
            throw new Failure("JEV_INVALID_JSON", false);
        }
    }

    @jakarta.annotation.PreDestroy
    void close() {
        http.shutdownNow();
    }

    public record Result(String verdict, String model, double confidence, Integer inputTokens) {}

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
