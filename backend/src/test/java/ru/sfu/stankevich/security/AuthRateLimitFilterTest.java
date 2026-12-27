package ru.sfu.stankevich.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import ru.sfu.stankevich.config.AppProperties;

class AuthRateLimitFilterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void blocksLoginAndRegisterAfterExceedingWindowLimitAndReturns429WithRetryAfter()
            throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        AuthRateLimitFilter filter = new AuthRateLimitFilter(true, 2, 60, objectMapper, clock);

        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest req = postRequest("/auth/login", "10.0.0.1");
            MockHttpServletResponse res = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();
            filter.doFilter(req, res, chain);
            assertThat(res.getStatus()).isEqualTo(200);
            assertThat(chain.getRequest()).isNotNull();
        }

        MockHttpServletRequest blockedReq = postRequest("/auth/login", "10.0.0.1");
        MockHttpServletResponse blockedRes = new MockHttpServletResponse();
        MockFilterChain blockedChain = new MockFilterChain();
        filter.doFilter(blockedReq, blockedRes, blockedChain);

        assertThat(blockedRes.getStatus()).isEqualTo(429);
        assertThat(blockedRes.getHeader("Retry-After")).isEqualTo("60");
        assertThat(blockedRes.getContentType()).startsWith("application/problem+json");
        assertThat(blockedChain.getRequest()).isNull();

        JsonNode body = objectMapper.readTree(blockedRes.getContentAsString());
        assertThat(body.get("status").asInt()).isEqualTo(429);
        assertThat(body.get("detail").asText()).contains("Too many requests");

        // Different path (/auth/register) has its own bucket
        MockHttpServletRequest regReq = postRequest("/auth/register", "10.0.0.1");
        MockHttpServletResponse regRes = new MockHttpServletResponse();
        MockFilterChain regChain = new MockFilterChain();
        filter.doFilter(regReq, regRes, regChain);
        assertThat(regRes.getStatus()).isEqualTo(200);
        assertThat(regChain.getRequest()).isNotNull();
    }

    @Test
    void resetsCounterAndCleansExpiredBucketsAfterWindowElapses() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        AuthRateLimitFilter filter = new AuthRateLimitFilter(true, 1, 30, objectMapper, clock);

        MockHttpServletRequest req1 = postRequest("/auth/login", "192.168.1.10");
        filter.doFilter(req1, new MockHttpServletResponse(), new MockFilterChain());

        MockHttpServletRequest req2 = postRequest("/auth/login", "192.168.1.10");
        MockHttpServletResponse blocked = new MockHttpServletResponse();
        filter.doFilter(req2, blocked, new MockFilterChain());
        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(filter.getBucketCount()).isEqualTo(1);

        // Advance past window — old bucket expires and is cleaned up
        clock.advanceSeconds(31);

        MockHttpServletRequest otherIp = postRequest("/auth/login", "192.168.1.20");
        MockHttpServletResponse otherRes = new MockHttpServletResponse();
        filter.doFilter(otherIp, otherRes, new MockFilterChain());
        assertThat(otherRes.getStatus()).isEqualTo(200);
        assertThat(filter.getBucketCount()).isEqualTo(1);
    }

    @Test
    void respectsXForwardedForAndIgnoresNonAuthOrDisabledRequests() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        AuthRateLimitFilter filter = new AuthRateLimitFilter(true, 1, 60, objectMapper, clock);

        MockHttpServletRequest forwarded1 = postRequest("/auth/register", "127.0.0.1");
        forwarded1.addHeader("X-Forwarded-For", "203.0.113.5, 10.0.0.1");
        filter.doFilter(forwarded1, new MockHttpServletResponse(), new MockFilterChain());

        MockHttpServletRequest forwarded2 = postRequest("/auth/register", "127.0.0.1");
        forwarded2.addHeader("X-Forwarded-For", "203.0.113.5, 10.0.0.2");
        MockHttpServletResponse res2 = new MockHttpServletResponse();
        filter.doFilter(forwarded2, res2, new MockFilterChain());
        assertThat(res2.getStatus()).isEqualTo(429);

        // GET /auth/me or POST /requests is never rate-limited
        MockHttpServletRequest getMe = new MockHttpServletRequest("GET", "/api/auth/me");
        getMe.setContextPath("/api");
        getMe.setServletPath("/auth/me");
        MockHttpServletResponse getMeRes = new MockHttpServletResponse();
        MockFilterChain getMeChain = new MockFilterChain();
        filter.doFilter(getMe, getMeRes, getMeChain);
        assertThat(getMeChain.getRequest()).isNotNull();

        // Disabled via AppProperties allows unlimited requests
        AppProperties properties = new AppProperties();
        properties.getRateLimit().setEnabled(false);
        properties.getRateLimit().setMaxRequests(1);
        AuthRateLimitFilter disabledFilter = new AuthRateLimitFilter(properties, objectMapper);
        for (int i = 0; i < 5; i++) {
            MockHttpServletResponse res = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();
            disabledFilter.doFilter(postRequest("/auth/login", "10.0.0.5"), res, chain);
            assertThat(res.getStatus()).isEqualTo(200);
            assertThat(chain.getRequest()).isNotNull();
        }
    }

    private MockHttpServletRequest postRequest(String servletPath, String remoteAddr) {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api" + servletPath);
        req.setContextPath("/api");
        req.setServletPath(servletPath);
        req.setRemoteAddr(remoteAddr);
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
