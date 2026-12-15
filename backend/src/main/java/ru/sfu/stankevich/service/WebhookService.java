package ru.sfu.stankevich.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import ru.sfu.stankevich.config.AppProperties;
import ru.sfu.stankevich.domain.RepairRequest;

/**
 * Отправляет исходящие HTTP-вебхуки о событиях жизненного цикла заявок строго после фиксации
 * транзакции.
 */
@Service
public class WebhookService {

    private static final Logger LOG = LoggerFactory.getLogger(WebhookService.class);

    private final AppProperties appProperties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public WebhookService(AppProperties appProperties, ObjectMapper objectMapper) {
        this.appProperties = appProperties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    }

    public void dispatchAfterCommit(String event, RepairRequest request) {
        String targetUrl =
                appProperties.getWebhook() != null ? appProperties.getWebhook().getUrl() : null;
        if (targetUrl == null || targetUrl.isBlank() || request == null) {
            return;
        }

        Map<String, Object> payload = buildPayload(event, request);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            sendPayload(targetUrl.trim(), payload);
                        }
                    });
        } else {
            sendPayload(targetUrl.trim(), payload);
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

    void sendPayload(String targetUrl, Map<String, Object> payload) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            long timeoutMs = Math.max(500L, appProperties.getWebhook().getTimeoutMs());
            HttpRequest httpRequest =
                    HttpRequest.newBuilder()
                            .uri(URI.create(targetUrl))
                            .timeout(Duration.ofMillis(timeoutMs))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(json))
                            .build();
            HttpResponse<String> response =
                    httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 400) {
                LOG.warn(
                        "Webhook {} returned HTTP {} for event {}",
                        targetUrl,
                        response.statusCode(),
                        payload.get("event"));
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            LOG.warn("Webhook {} interrupted: {}", targetUrl, ex.getMessage());
        } catch (IOException | IllegalArgumentException ex) {
            LOG.warn("Failed to deliver webhook {}: {}", targetUrl, ex.getMessage());
        }
    }
}
