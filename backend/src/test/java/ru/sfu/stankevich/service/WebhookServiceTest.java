package ru.sfu.stankevich.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import ru.sfu.stankevich.config.AppProperties;
import ru.sfu.stankevich.domain.Machine;
import ru.sfu.stankevich.domain.RepairRequest;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.enums.RequestStatus;

class WebhookServiceTest {

    private static final WebhookService.HostResolver PUBLIC_HOST_RESOLVER =
            host ->
                    new InetAddress[] {
                        InetAddress.getByAddress(new byte[] {93, (byte) 184, (byte) 216, 34})
                    };

    @Test
    void buildsPayloadWithRequestMetadataAndSkipsBlankUrl() {
        AppProperties props = new AppProperties();
        WebhookService service = new WebhookService(props, new ObjectMapper());
        try {
            User client = new User();
            client.setId(UUID.randomUUID());
            Machine machine = new Machine();
            machine.setMachineName("ЧПУ Haas");
            RepairRequest req = new RepairRequest();
            req.setId(UUID.randomUUID());
            req.setClient(client);
            req.setMachine(machine);
            req.setStatus(RequestStatus.NEW);

            // Should safely no-op when webhook URL is blank
            service.dispatchAfterCommit("request_created", req);

            Map<String, Object> payload = service.buildPayload("request_created", req);
            assertThat(payload)
                    .containsEntry("event", "request_created")
                    .containsEntry("request_id", req.getId())
                    .containsEntry("machine_name", "ЧПУ Haas")
                    .containsEntry("status", "new")
                    .containsEntry("client_id", client.getId());
            assertThat(WebhookService.resolveTimeoutMs(props)).isEqualTo(3000L);
        } finally {
            service.shutdown();
        }
    }

    @Test
    void sanitizesUrlsAndBlocksPrivateOrLoopbackSsrfAddresses() throws Exception {
        assertThat(
                        WebhookService.sanitizeUrlForLog(
                                URI.create("https://hooks.example.com:8443/secret/token?key=123")))
                .isEqualTo("https://hooks.example.com:8443/...");

        assertThat(WebhookService.isDisallowedAddress(InetAddress.getByName("127.0.0.1"))).isTrue();
        assertThat(WebhookService.isDisallowedAddress(InetAddress.getByName("10.0.0.5"))).isTrue();
        assertThat(WebhookService.isDisallowedAddress(InetAddress.getByName("192.168.1.1")))
                .isTrue();
        assertThat(WebhookService.isDisallowedAddress(InetAddress.getByName("169.254.169.254")))
                .isTrue();
        assertThat(WebhookService.isDisallowedAddress(InetAddress.getByName("100.64.0.1")))
                .isTrue();
        assertThat(WebhookService.isDisallowedAddress(InetAddress.getByName("fc00::1"))).isTrue();
        assertThat(WebhookService.isDisallowedAddress(InetAddress.getByName("93.184.216.34")))
                .isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void enforcesHttpsBlocksPrivateIpAndSignsPayloadWithHmacSha256() throws Exception {
        AppProperties props = new AppProperties();
        props.getWebhook().setRequireHttps(true);
        props.getWebhook().setBlockPrivateIps(true);
        props.getWebhook().setSecret("super-webhook-signing-secret");

        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<Void> ok200 = mock(HttpResponse.class);
        when(ok200.statusCode()).thenReturn(200);
        when(httpClient.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(CompletableFuture.completedFuture(ok200));

        ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
        WebhookService service =
                new WebhookService(
                        props,
                        new ObjectMapper(),
                        httpClient,
                        executor,
                        executor,
                        2,
                        10L,
                        host -> {
                            if (host.contains("internal")) {
                                return new InetAddress[] {
                                    InetAddress.getByAddress(new byte[] {127, 0, 0, 1})
                                };
                            }
                            return PUBLIC_HOST_RESOLVER.resolve(host);
                        });
        try {
            // Plain HTTP rejected when requireHttps=true
            service.sendPayloadAsync("http://hooks.example.test/insecure", Map.of("event", "test"))
                    .get(5, TimeUnit.SECONDS);
            // Private/loopback IP rejected when blockPrivateIps=true
            service.sendPayloadAsync("https://internal.example.test/hook", Map.of("event", "test"))
                    .get(5, TimeUnit.SECONDS);
            verify(httpClient, never()).sendAsync(any(), any());

            // Public HTTPS allowed, uses discarding body handler, signed with HMAC-SHA256
            service.sendPayloadAsync("https://hooks.example.test/secure", Map.of("event", "test"))
                    .get(5, TimeUnit.SECONDS);

            ArgumentCaptor<HttpRequest> reqCaptor = ArgumentCaptor.forClass(HttpRequest.class);
            verify(httpClient, times(1)).sendAsync(reqCaptor.capture(), any());
            String expectedSig =
                    "sha256="
                            + WebhookService.computeHmacSha256(
                                    "super-webhook-signing-secret", "{\"event\":\"test\"}");
            assertThat(reqCaptor.getValue().headers().firstValue(WebhookService.SIGNATURE_HEADER))
                    .contains(expectedSig);
        } finally {
            service.shutdown();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void retriesOn5xxAndSucceedsAsync() throws Exception {
        AppProperties props = new AppProperties();
        props.getWebhook().setUrl("https://hooks.example.test/stankevich");
        props.getWebhook().setTimeoutMs(1500L);

        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<Void> err503 = mock(HttpResponse.class);
        when(err503.statusCode()).thenReturn(503);
        HttpResponse<Void> ok200 = mock(HttpResponse.class);
        when(ok200.statusCode()).thenReturn(200);

        when(httpClient.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(CompletableFuture.completedFuture(err503))
                .thenReturn(CompletableFuture.completedFuture(ok200));

        ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
        WebhookService service =
                new WebhookService(
                        props,
                        new ObjectMapper(),
                        httpClient,
                        executor,
                        executor,
                        3,
                        10L,
                        PUBLIC_HOST_RESOLVER);
        try {
            service.sendPayloadAsync(
                            "https://hooks.example.test/stankevich", Map.of("event", "test"))
                    .get(5, TimeUnit.SECONDS);

            verify(httpClient, times(2)).sendAsync(any(), any());
        } finally {
            service.shutdown();
        }
        assertThat(executor.isShutdown()).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void retriesOnIoErrorUpToMaxAttemptsAndDoesNotRetry4xx() throws Exception {
        AppProperties props = new AppProperties();
        HttpClient httpClient = mock(HttpClient.class);

        when(httpClient.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(CompletableFuture.failedFuture(new IOException("connection refused")));

        ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
        WebhookService service =
                new WebhookService(
                        props,
                        new ObjectMapper(),
                        httpClient,
                        executor,
                        executor,
                        2,
                        10L,
                        PUBLIC_HOST_RESOLVER);
        try {
            service.sendPayloadAsync(
                            "https://hooks.example.test/fail", Map.of("event", "status_changed"))
                    .get(5, TimeUnit.SECONDS);
            verify(httpClient, times(2)).sendAsync(any(), any());
        } finally {
            service.shutdown();
        }

        HttpClient client400 = mock(HttpClient.class);
        HttpResponse<Void> badReq = mock(HttpResponse.class);
        when(badReq.statusCode()).thenReturn(400);
        when(client400.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(CompletableFuture.completedFuture(badReq));

        ScheduledExecutorService executor2 = Executors.newSingleThreadScheduledExecutor();
        WebhookService service2 =
                new WebhookService(
                        props,
                        new ObjectMapper(),
                        client400,
                        executor2,
                        executor2,
                        3,
                        10L,
                        PUBLIC_HOST_RESOLVER);
        try {
            service2.sendPayloadAsync("https://hooks.example.test/bad", Map.of("event", "x"))
                    .get(5, TimeUnit.SECONDS);
            verify(client400, times(1)).sendAsync(any(), any());
        } finally {
            service2.shutdown();
        }
    }
}
