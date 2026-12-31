package com.zeti.uba.etl.extract;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

@Component
class LokiTailClient {
    private static final Logger LOG = LoggerFactory.getLogger(LokiTailClient.class);
    private static final String QUERY = "{service=\"zetty-backend\",stream=\"security\"}";

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5)).build();
    private final LokiMessageQueue inbox;
    private final URI tailUri;
    private CompletableFuture<WebSocket> connection;

    LokiTailClient(LokiMessageQueue inbox, @Value("${uba.loki-url}") String lokiUrl) {
        this.inbox = inbox;
        URI uri = URI.create(lokiUrl);
        String scheme = switch (uri.getScheme()) {
            case "http" -> "ws";
            case "https" -> "wss";
            default -> throw new IllegalArgumentException("uba.loki-url must use HTTP or HTTPS");
        };
        tailUri = UriComponentsBuilder.fromUriString(lokiUrl)
                .scheme(scheme).pathSegment("loki", "api", "v1", "tail")
                .queryParam("query", "{logql}")
                .encode().buildAndExpand(QUERY).toUri();
    }

    @Scheduled(fixedDelayString = "${uba.reconnect-delay-ms:3000}")
    synchronized void maintainConnection() {
        if (connection != null && !connection.isCompletedExceptionally()) {
            WebSocket socket = connection.getNow(null);
            if (socket == null || (!socket.isInputClosed() && !socket.isOutputClosed())) {
                return;
            }
            socket.abort();
        }

        connection = http.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .buildAsync(tailUri, new TailListener())
                .whenComplete((socket, failure) -> {
                    if (failure != null) {
                        inbox.markLoss();
                        LOG.warn("Loki tail connection failed");
                    }
                });
    }

    @PreDestroy
    synchronized void stop() {
        if (connection != null) {
            connection.thenAccept(WebSocket::abort);
        }
        http.shutdownNow();
    }

    private final class TailListener implements WebSocket.Listener {
        private final StringBuilder partial = new StringBuilder();

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            if (data.length() > LokiMessageQueue.MAX_MESSAGE_CHARS - partial.length()) {
                return reject(socket, "TEXT_MESSAGE_TOO_LARGE", partial.length() + data.length());
            }
            partial.append(data);
            if (last) {
                inbox.offer(partial.toString());
                partial.setLength(0);
            }
            socket.request(1);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletionStage<?> onBinary(WebSocket socket, ByteBuffer data, boolean last) {
            return reject(socket, "BINARY_FRAME", data.remaining());
        }

        @Override
        public CompletionStage<?> onClose(WebSocket socket, int statusCode, String reason) {
            inbox.markLoss();
            LOG.warn("Loki tail disconnected with code {}", statusCode);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void onError(WebSocket socket, Throwable error) {
            reject(socket, "WEBSOCKET_ERROR_" + error.getClass().getSimpleName(), 0);
        }

        private CompletionStage<?> reject(WebSocket socket, String reason, int observedChars) {
            inbox.markLoss();
            socket.abort();
            LOG.warn("Loki tail stream interrupted: reason={}, observedChars={}", reason, observedChars);
            return CompletableFuture.completedFuture(null);
        }
    }
}
