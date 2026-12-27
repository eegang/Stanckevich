package ru.sfu.stankevich.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import ru.sfu.stankevich.config.AppProperties;
import ru.sfu.stankevich.domain.RepairRequest;

/**
 * Асинхронно отправляет исходящие HTTP-вебхуки о событиях жизненного цикла заявок строго после
 * фиксации транзакции, с проверкой HTTPS (L4), опциональной HMAC-SHA256 подписью, таймаутами,
 * экспоненциальным backoff при 5xx/сетевых ошибках и корректным завершением фонового пула.
 */
@Service
public class WebhookService {

    public static final String SIGNATURE_HEADER = "X-Webhook-Signature";

    private static final Logger LOG = LoggerFactory.getLogger(WebhookService.class);
    private static final int DEFAULT_MAX_ATTEMPTS = 3;
    private static final long DEFAULT_INITIAL_BACKOFF_MS = 250L;
    private static final long MIN_TIMEOUT_MS = 500L;

    private final AppProperties appProperties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final ScheduledExecutorService executor;
    private final int maxAttempts;
    private final long initialBackoffMs;

    @Autowired
    public WebhookService(AppProperties appProperties, ObjectMapper objectMapper) {
        this.appProperties = appProperties;
        this.objectMapper = objectMapper;
        this.maxAttempts = DEFAULT_MAX_ATTEMPTS;
        this.initialBackoffMs = DEFAULT_INITIAL_BACKOFF_MS;
        this.executor = createExecutor();
        long timeoutMs = resolveTimeoutMs(appProperties);
        this.httpClient =
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofMillis(timeoutMs))
                        .executor(this.executor)
                        .build();
    }

    WebhookService(
            AppProperties appProperties,
            ObjectMapper objectMapper,
            HttpClient httpClient,
            ScheduledExecutorService executor,
            int maxAttempts,
            long initialBackoffMs) {
        this.appProperties = appProperties;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
        this.executor = executor;
        this.maxAttempts = Math.max(1, maxAttempts);
        this.initialBackoffMs = Math.max(0L, initialBackoffMs);
    }

    public void dispatchAfterCommit(String event, RepairRequest request) {
        String targetUrl =
                appProperties.getWebhook() != null ? appProperties.getWebhook().getUrl() : null;
        if (targetUrl == null || targetUrl.isBlank() || request == null) {
            return;
        }

        Map<String, Object> payload = buildPayload(event, request);
        String trimmedUrl = targetUrl.trim();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            fireAndForget(trimmedUrl, payload);
                        }
                    });
        } else {
            fireAndForget(trimmedUrl, payload);
        }
    }

    Map<String, Object> buildPayload(String event, RepairRequest request) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("event", event);
        payload.put("request_id", request.getId());
        payload.put(
                "machine_name",
                request.getMachine() != null ? request.getMachine().getMachineName() : null);
        payload.put("status", request.getStatus() != null ? request.getStatus().getValue() : null);
        payload.put("client_id", request.getClient() != null ? request.getClient().getId() : null);
        payload.put(
                "assigned_to",
                request.getAssignedTo() != null ? request.getAssignedTo().getId() : null);
        payload.put("timestamp", Instant.now().toString());
        return payload;
    }

    CompletableFuture<Void> sendPayloadAsync(String targetUrl, Map<String, Object> payload) {
        String json;
        HttpRequest httpRequest;
        try {
            URI uri = URI.create(targetUrl);
            if (!isAllowedScheme(uri)) {
                LOG.warn("Refusing to deliver webhook over disallowed scheme: {}", uri.getScheme());
                return CompletableFuture.completedFuture(null);
            }

            json = objectMapper.writeValueAsString(payload);
            long timeoutMs = resolveTimeoutMs(appProperties);
            HttpRequest.Builder builder =
                    HttpRequest.newBuilder()
                            .uri(uri)
                            .timeout(Duration.ofMillis(timeoutMs))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(json));

            String secret =
                    appProperties.getWebhook() != null
                            ? appProperties.getWebhook().getSecret()
                            : null;
            if (secret != null && !secret.isBlank()) {
                builder.header(SIGNATURE_HEADER, "sha256=" + computeHmacSha256(secret, json));
            }
            httpRequest = builder.build();
        } catch (JsonProcessingException | IllegalArgumentException ex) {
            LOG.warn("Failed to build webhook request {}: {}", targetUrl, ex.getMessage());
            return CompletableFuture.completedFuture(null);
        }

        Object event = payload.get("event");
        return attemptSend(targetUrl, event, httpRequest, 1);
    }

    private boolean isAllowedScheme(URI uri) {
        String scheme = uri.getScheme();
        if (scheme == null) {
            return false;
        }
        boolean requireHttps =
                appProperties.getWebhook() != null && appProperties.getWebhook().isRequireHttps();
        if (requireHttps) {
            return "https".equalsIgnoreCase(scheme);
        }
        return "https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme);
    }

    static String computeHmacSha256(String secret, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal(body.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA256 algorithm unavailable", ex);
        }
    }

    private void fireAndForget(String targetUrl, Map<String, Object> payload) {
        sendPayloadAsync(targetUrl, payload)
                .exceptionally(
                        ex -> {
                            LOG.warn(
                                    "Unexpected error delivering webhook {}: {}",
                                    targetUrl,
                                    ex.getMessage());
                            return null;
                        });
    }

    private CompletableFuture<Void> attemptSend(
            String targetUrl, Object event, HttpRequest httpRequest, int attempt) {
        return httpClient
                .sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
                .handle((response, error) -> new AttemptOutcome(response, error))
                .thenCompose(
                        outcome -> {
                            if (outcome.error() != null) {
                                if (attempt < maxAttempts && !executor.isShutdown()) {
                                    long delayMs = computeBackoffMs(attempt);
                                    LOG.debug(
                                            "Webhook {} attempt {}/{} failed ({}); retrying in"
                                                    + " {}ms",
                                            targetUrl,
                                            attempt,
                                            maxAttempts,
                                            outcome.error().getMessage(),
                                            delayMs);
                                    return scheduleRetry(
                                            targetUrl, event, httpRequest, attempt + 1, delayMs);
                                }
                                LOG.warn(
                                        "Failed to deliver webhook {} for event {} after {}"
                                                + " attempts: {}",
                                        targetUrl,
                                        event,
                                        attempt,
                                        outcome.error().getMessage());
                                return CompletableFuture.completedFuture(null);
                            }

                            int status = outcome.response().statusCode();
                            if (status >= 500 && attempt < maxAttempts && !executor.isShutdown()) {
                                long delayMs = computeBackoffMs(attempt);
                                LOG.debug(
                                        "Webhook {} returned HTTP {} (attempt {}/{}); retrying in"
                                                + " {}ms",
                                        targetUrl,
                                        status,
                                        attempt,
                                        maxAttempts,
                                        delayMs);
                                return scheduleRetry(
                                        targetUrl, event, httpRequest, attempt + 1, delayMs);
                            }
                            if (status >= 400) {
                                LOG.warn(
                                        "Webhook {} returned HTTP {} for event {} (attempt {}/{})",
                                        targetUrl,
                                        status,
                                        event,
                                        attempt,
                                        maxAttempts);
                            }
                            return CompletableFuture.completedFuture(null);
                        });
    }

    private CompletableFuture<Void> scheduleRetry(
            String targetUrl,
            Object event,
            HttpRequest httpRequest,
            int nextAttempt,
            long delayMs) {
        CompletableFuture<Void> retryFuture = new CompletableFuture<>();
        try {
            executor.schedule(
                    () ->
                            attemptSend(targetUrl, event, httpRequest, nextAttempt)
                                    .whenComplete(
                                            (ignored, err) -> {
                                                if (err != null) {
                                                    retryFuture.completeExceptionally(err);
                                                } else {
                                                    retryFuture.complete(null);
                                                }
                                            }),
                    delayMs,
                    TimeUnit.MILLISECONDS);
        } catch (RuntimeException ex) {
            LOG.warn("Could not schedule webhook retry for {}: {}", targetUrl, ex.getMessage());
            retryFuture.complete(null);
        }
        return retryFuture;
    }

    private long computeBackoffMs(int attempt) {
        return initialBackoffMs * (1L << Math.min(attempt - 1, 10));
    }

    static long resolveTimeoutMs(AppProperties properties) {
        long configured =
                properties != null && properties.getWebhook() != null
                        ? properties.getWebhook().getTimeoutMs()
                        : 3000L;
        return Math.max(MIN_TIMEOUT_MS, configured);
    }

    private static ScheduledExecutorService createExecutor() {
        AtomicInteger counter = new AtomicInteger(1);
        return Executors.newScheduledThreadPool(
                2,
                runnable -> {
                    Thread thread =
                            new Thread(runnable, "webhook-sender-" + counter.getAndIncrement());
                    thread.setDaemon(true);
                    return thread;
                });
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
    }

    private record AttemptOutcome(HttpResponse<String> response, Throwable error) {}
}
