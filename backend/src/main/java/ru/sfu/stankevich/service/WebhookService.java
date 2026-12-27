package ru.sfu.stankevich.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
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
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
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
 * фиксации транзакции: с проверкой HTTPS и SSRF-блокировкой приватных IP (C-4, L4), ограниченной
 * очередью отправки, {@link HttpResponse.BodyHandlers#discarding()} против OOM, маскированием URL в
 * логах и опциональной HMAC-SHA256 подписью.
 */
@Service
public class WebhookService {

    public static final String SIGNATURE_HEADER = "X-Webhook-Signature";

    private static final Logger LOG = LoggerFactory.getLogger(WebhookService.class);
    private static final int DEFAULT_MAX_ATTEMPTS = 3;
    private static final long DEFAULT_INITIAL_BACKOFF_MS = 250L;
    private static final long MIN_TIMEOUT_MS = 500L;
    private static final int MAX_QUEUE_CAPACITY = 100;

    private final AppProperties appProperties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final ExecutorService executor;
    private final ScheduledExecutorService retryScheduler;
    private final int maxAttempts;
    private final long initialBackoffMs;
    private final HostResolver hostResolver;

    @Autowired
    public WebhookService(AppProperties appProperties, ObjectMapper objectMapper) {
        this.appProperties = appProperties;
        this.objectMapper = objectMapper;
        this.maxAttempts = DEFAULT_MAX_ATTEMPTS;
        this.initialBackoffMs = DEFAULT_INITIAL_BACKOFF_MS;
        this.executor = createBoundedExecutor();
        this.retryScheduler = createRetryScheduler();
        this.hostResolver = InetAddress::getAllByName;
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
        this(
                appProperties,
                objectMapper,
                httpClient,
                executor,
                executor,
                maxAttempts,
                initialBackoffMs,
                InetAddress::getAllByName);
    }

    WebhookService(
            AppProperties appProperties,
            ObjectMapper objectMapper,
            HttpClient httpClient,
            ExecutorService executor,
            ScheduledExecutorService retryScheduler,
            int maxAttempts,
            long initialBackoffMs,
            HostResolver hostResolver) {
        this.appProperties = appProperties;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
        this.executor = executor;
        this.retryScheduler = retryScheduler;
        this.maxAttempts = Math.max(1, maxAttempts);
        this.initialBackoffMs = Math.max(0L, initialBackoffMs);
        this.hostResolver = hostResolver;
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
        URI uri;
        String safeUrl;
        String json;
        HttpRequest httpRequest;
        try {
            uri = URI.create(targetUrl);
            safeUrl = sanitizeUrlForLog(uri);
            if (!isAllowedScheme(uri)) {
                LOG.warn("Refusing to deliver webhook over disallowed scheme: {}", uri.getScheme());
                return CompletableFuture.completedFuture(null);
            }
            if (isBlockedBySsrfPolicy(uri)) {
                LOG.warn(
                        "Refusing to deliver webhook {} due to private/disallowed target IP",
                        safeUrl);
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
            LOG.warn("Failed to build webhook request: {}", ex.getMessage());
            return CompletableFuture.completedFuture(null);
        }

        Object event = payload.get("event");
        return attemptSend(safeUrl, event, httpRequest, 1);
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

    private boolean isBlockedBySsrfPolicy(URI uri) {
        boolean blockPrivate =
                appProperties.getWebhook() == null
                        || appProperties.getWebhook().isBlockPrivateIps();
        if (!blockPrivate) {
            return false;
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            return true;
        }
        try {
            InetAddress[] addresses = hostResolver.resolve(host);
            if (addresses.length == 0) {
                return true;
            }
            for (InetAddress address : addresses) {
                if (isDisallowedAddress(address)) {
                    return true;
                }
            }
            return false;
        } catch (UnknownHostException ex) {
            LOG.warn("Could not resolve webhook host {}", sanitizeUrlForLog(uri));
            return true;
        }
    }

    static boolean isDisallowedAddress(InetAddress address) {
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        if (address instanceof Inet6Address inet6) {
            byte[] bytes = inet6.getAddress();
            // Unique local IPv6 addresses: fc00::/7
            if ((bytes[0] & 0xFE) == 0xFC) {
                return true;
            }
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int b0 = bytes[0] & 0xFF;
            int b1 = bytes[1] & 0xFF;
            // Carrier-grade NAT 100.64.0.0/10
            if (b0 == 100 && b1 >= 64 && b1 <= 127) {
                return true;
            }
        }
        return false;
    }

    static String sanitizeUrlForLog(URI uri) {
        if (uri == null) {
            return "<invalid>";
        }
        String scheme = uri.getScheme() != null ? uri.getScheme() : "";
        String host = uri.getHost() != null ? uri.getHost() : "<unknown>";
        String portPart = uri.getPort() > 0 ? ":" + uri.getPort() : "";
        return scheme + "://" + host + portPart + "/...";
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
        try {
            sendPayloadAsync(targetUrl, payload)
                    .exceptionally(
                            ex -> {
                                LOG.warn(
                                        "Unexpected error delivering webhook: {}", ex.getMessage());
                                return null;
                            });
        } catch (RejectedExecutionException ex) {
            LOG.warn("Webhook delivery queue is full; dropping event {}", payload.get("event"));
        }
    }

    private CompletableFuture<Void> attemptSend(
            String safeUrl, Object event, HttpRequest httpRequest, int attempt) {
        CompletableFuture<HttpResponse<Void>> responseFuture;
        try {
            responseFuture =
                    httpClient.sendAsync(httpRequest, HttpResponse.BodyHandlers.discarding());
        } catch (RejectedExecutionException ex) {
            LOG.warn("Webhook executor queue full; dropping {} for event {}", safeUrl, event);
            return CompletableFuture.completedFuture(null);
        }

        return responseFuture
                .handle((response, error) -> new AttemptOutcome(response, error))
                .thenCompose(
                        outcome -> {
                            if (outcome.error() != null) {
                                if (attempt < maxAttempts && !retryScheduler.isShutdown()) {
                                    long delayMs = computeBackoffMs(attempt);
                                    LOG.debug(
                                            "Webhook {} attempt {}/{} failed ({}); retrying in"
                                                    + " {}ms",
                                            safeUrl,
                                            attempt,
                                            maxAttempts,
                                            outcome.error().getMessage(),
                                            delayMs);
                                    return scheduleRetry(
                                            safeUrl, event, httpRequest, attempt + 1, delayMs);
                                }
                                LOG.warn(
                                        "Failed to deliver webhook {} for event {} after {}"
                                                + " attempts: {}",
                                        safeUrl,
                                        event,
                                        attempt,
                                        outcome.error().getMessage());
                                return CompletableFuture.completedFuture(null);
                            }

                            int status = outcome.response().statusCode();
                            if (status >= 500
                                    && attempt < maxAttempts
                                    && !retryScheduler.isShutdown()) {
                                long delayMs = computeBackoffMs(attempt);
                                LOG.debug(
                                        "Webhook {} returned HTTP {} (attempt {}/{}); retrying in"
                                                + " {}ms",
                                        safeUrl,
                                        status,
                                        attempt,
                                        maxAttempts,
                                        delayMs);
                                return scheduleRetry(
                                        safeUrl, event, httpRequest, attempt + 1, delayMs);
                            }
                            if (status >= 400) {
                                LOG.warn(
                                        "Webhook {} returned HTTP {} for event {} (attempt {}/{})",
                                        safeUrl,
                                        status,
                                        event,
                                        attempt,
                                        maxAttempts);
                            }
                            return CompletableFuture.completedFuture(null);
                        });
    }

    private CompletableFuture<Void> scheduleRetry(
            String safeUrl, Object event, HttpRequest httpRequest, int nextAttempt, long delayMs) {
        CompletableFuture<Void> retryFuture = new CompletableFuture<>();
        try {
            retryScheduler.schedule(
                    () ->
                            attemptSend(safeUrl, event, httpRequest, nextAttempt)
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
            LOG.warn("Could not schedule webhook retry for {}: {}", safeUrl, ex.getMessage());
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

    private static ExecutorService createBoundedExecutor() {
        AtomicInteger counter = new AtomicInteger(1);
        return new ThreadPoolExecutor(
                2,
                4,
                60L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(MAX_QUEUE_CAPACITY),
                runnable -> {
                    Thread thread =
                            new Thread(runnable, "webhook-sender-" + counter.getAndIncrement());
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }

    private static ScheduledExecutorService createRetryScheduler() {
        return Executors.newSingleThreadScheduledExecutor(
                runnable -> {
                    Thread thread = new Thread(runnable, "webhook-retry");
                    thread.setDaemon(true);
                    return thread;
                });
    }

    @PreDestroy
    public void shutdown() {
        retryScheduler.shutdown();
        executor.shutdown();
        try {
            if (!retryScheduler.awaitTermination(5, TimeUnit.SECONDS)) {
                retryScheduler.shutdownNow();
            }
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            retryScheduler.shutdownNow();
            executor.shutdownNow();
        }
    }

    @FunctionalInterface
    interface HostResolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    private record AttemptOutcome(HttpResponse<Void> response, Throwable error) {}
}
