package ru.sfu.stankevich.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import ru.sfu.stankevich.config.AppProperties;
import ru.sfu.stankevich.domain.enums.Role;

class AuthRateLimitFilterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void ignoresSpoofedXForwardedForWhenTrustProxyFalseAndUsesRightmostWhenTrue() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        AuthRateLimitFilter directFilter =
                new AuthRateLimitFilter(true, false, 1, 10, 30, 60, objectMapper, clock);

        MockHttpServletRequest spoof1 =
                postJson("/auth/login", "10.0.0.1", "{\"email\":\"a@test.com\"}");
        spoof1.addHeader("X-Forwarded-For", "198.51.100.1");
        spoof1.addHeader("X-Real-IP", "198.51.100.2");
        directFilter.doFilter(spoof1, new MockHttpServletResponse(), new MockFilterChain());

        // Different spoofed headers from same remoteAddr still hit the limit
        MockHttpServletRequest spoof2 =
                postJson("/auth/login", "10.0.0.1", "{\"email\":\"b@test.com\"}");
        spoof2.addHeader("X-Forwarded-For", "198.51.100.99");
        spoof2.addHeader("X-Real-IP", "198.51.100.98");
        MockHttpServletResponse blocked = new MockHttpServletResponse();
        directFilter.doFilter(spoof2, blocked, new MockFilterChain());
        assertThat(blocked.getStatus()).isEqualTo(429);

        // With trustProxy=true, rightmost X-Forwarded-For is trusted (ignoring leftmost spoofed IP)
        AuthRateLimitFilter proxyFilter =
                new AuthRateLimitFilter(true, true, 1, 10, 30, 60, objectMapper, clock);
        MockHttpServletRequest xff1 =
                postJson("/auth/login", "172.18.0.5", "{\"email\":\"c@test.com\"}");
        xff1.addHeader("X-Forwarded-For", "1.2.3.4, 203.0.113.7");
        proxyFilter.doFilter(xff1, new MockHttpServletResponse(), new MockFilterChain());

        MockHttpServletRequest xff2 =
                postJson("/auth/login", "172.18.0.5", "{\"email\":\"d@test.com\"}");
        xff2.addHeader("X-Forwarded-For", "5.6.7.8, 203.0.113.7");
        MockHttpServletResponse proxyBlocked = new MockHttpServletResponse();
        proxyFilter.doFilter(xff2, proxyBlocked, new MockFilterChain());
        assertThat(proxyBlocked.getStatus()).isEqualTo(429);
        assertThat(proxyBlocked.getHeader("Retry-After")).isEqualTo("60");
        JsonNode body = objectMapper.readTree(proxyBlocked.getContentAsString());
        assertThat(body.get("status").asInt()).isEqualTo(429);
    }

    @Test
    void enforcesPerEmailLimitAcrossDifferentIpsAndPreservesRequestBody() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        AuthRateLimitFilter filter =
                new AuthRateLimitFilter(true, true, 20, 2, 30, 60, objectMapper, clock);

        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest req =
                    postJson(
                            "/auth/login",
                            "172.18.0.5",
                            "{\"email\":\"Manager@Test.com\",\"password\":\"x\"}");
            req.addHeader("X-Real-IP", "203.0.113." + (10 + i));
            MockFilterChain chain = new MockFilterChain();
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, chain);
            assertThat(res.getStatus()).isEqualTo(200);
            assertThat(chain.getRequest()).isNotNull();
            // Verify downstream still receives the full JSON payload
            String downstreamBody =
                    new String(
                            chain.getRequest().getInputStream().readAllBytes(),
                            StandardCharsets.UTF_8);
            assertThat(downstreamBody).contains("Manager@Test.com");
        }

        // 3rd attempt from a brand-new IP for the same email is blocked
        MockHttpServletRequest third =
                postJson("/auth/login", "172.18.0.5", "{\"email\":\"manager@test.com\"}");
        third.addHeader("X-Real-IP", "203.0.113.99");
        MockHttpServletResponse res3 = new MockHttpServletResponse();
        filter.doFilter(third, res3, new MockFilterChain());
        assertThat(res3.getStatus()).isEqualTo(429);
    }

    @Test
    void enforcesPerUserRateLimitOnCreateRequestAndUpload() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        AuthRateLimitFilter filter =
                new AuthRateLimitFilter(true, false, 20, 10, 2, 60, objectMapper, clock);

        UserPrincipal principal =
                new UserPrincipal(UUID.randomUUID(), "c@test.com", "Client", Role.CLIENT, true);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new UsernamePasswordAuthenticationToken(
                                principal, null, principal.getAuthorities()));

        for (int i = 0; i < 2; i++) {
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(postJson("/requests", "10.0.0.1", "{}"), res, new MockFilterChain());
            assertThat(res.getStatus()).isEqualTo(200);
        }

        MockHttpServletResponse blockedCreate = new MockHttpServletResponse();
        filter.doFilter(
                postJson("/requests", "10.0.0.1", "{}"), blockedCreate, new MockFilterChain());
        assertThat(blockedCreate.getStatus()).isEqualTo(429);

        // Upload has its own per-user bucket
        MockHttpServletResponse uploadRes = new MockHttpServletResponse();
        filter.doFilter(
                postJson("/requests/" + UUID.randomUUID() + "/upload", "10.0.0.1", ""),
                uploadRes,
                new MockFilterChain());
        assertThat(uploadRes.getStatus()).isEqualTo(200);
    }

    @Test
    void cleansExpiredBucketsAndRespectsDisabledFlag() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        AuthRateLimitFilter filter =
                new AuthRateLimitFilter(true, false, 1, 10, 30, 30, objectMapper, clock);

        filter.doFilter(
                postJson("/auth/register", "192.168.1.10", "{}"),
                new MockHttpServletResponse(),
                new MockFilterChain());
        assertThat(filter.getBucketCount()).isEqualTo(1);

        clock.advanceSeconds(31);

        MockHttpServletResponse nextRes = new MockHttpServletResponse();
        filter.doFilter(
                postJson("/auth/register", "192.168.1.20", "{}"), nextRes, new MockFilterChain());
        assertThat(nextRes.getStatus()).isEqualTo(200);
        assertThat(filter.getBucketCount()).isEqualTo(1);

        AppProperties properties = new AppProperties();
        properties.getRateLimit().setEnabled(false);
        AuthRateLimitFilter disabledFilter = new AuthRateLimitFilter(properties, objectMapper);
        for (int i = 0; i < 3; i++) {
            MockHttpServletResponse res = new MockHttpServletResponse();
            disabledFilter.doFilter(
                    postJson("/auth/login", "10.0.0.5", "{}"), res, new MockFilterChain());
            assertThat(res.getStatus()).isEqualTo(200);
        }
    }

    private MockHttpServletRequest postJson(String servletPath, String remoteAddr, String json) {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api" + servletPath);
        req.setContextPath("/api");
        req.setServletPath(servletPath);
        req.setRemoteAddr(remoteAddr);
        req.setContentType("application/json");
        req.setContent(json.getBytes(StandardCharsets.UTF_8));
        return req;
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void advanceSeconds(long seconds) {
            current.updateAndGet(instant -> instant.plusSeconds(seconds));
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }
}
