package ru.sfu.stankevich.security;

import static org.assertj.core.api.Assertions.assertThat;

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
                req("POST", "/auth/login", "10.0.0.1", "{\"email\":\"a@test.com\"}");
        spoof1.addHeader("X-Forwarded-For", "198.51.100.1");
        directFilter.doFilter(spoof1, new MockHttpServletResponse(), new MockFilterChain());

        MockHttpServletRequest spoof2 =
                req("POST", "/auth/login", "10.0.0.1", "{\"email\":\"b@test.com\"}");
        spoof2.addHeader("X-Forwarded-For", "198.51.100.99");
        MockHttpServletResponse blocked = new MockHttpServletResponse();
        directFilter.doFilter(spoof2, blocked, new MockFilterChain());
        assertThat(blocked.getStatus()).isEqualTo(429);

        AuthRateLimitFilter proxyFilter =
                new AuthRateLimitFilter(true, true, 1, 10, 30, 60, objectMapper, clock);
        MockHttpServletRequest xff1 =
                req("POST", "/auth/login", "172.18.0.5", "{\"email\":\"c@test.com\"}");
        xff1.addHeader("X-Forwarded-For", "1.2.3.4, 203.0.113.7");
        proxyFilter.doFilter(xff1, new MockHttpServletResponse(), new MockFilterChain());

        MockHttpServletRequest xff2 =
                req("POST", "/auth/login", "172.18.0.5", "{\"email\":\"d@test.com\"}");
        xff2.addHeader("X-Forwarded-For", "5.6.7.8, 203.0.113.7");
        MockHttpServletResponse proxyBlocked = new MockHttpServletResponse();
        proxyFilter.doFilter(xff2, proxyBlocked, new MockFilterChain());
        assertThat(proxyBlocked.getStatus()).isEqualTo(429);
        assertThat(proxyBlocked.getHeader("Retry-After")).isEqualTo("60");
    }

    @Test
    void keysLoginComboByIpAndEmailSoAttackersCannotLockOutOtherIps() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        AuthRateLimitFilter filter =
                new AuthRateLimitFilter(true, true, 20, 2, 30, 60, objectMapper, clock);

        // Attacker on 203.0.113.10 hits combo limit for manager@test.com
        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest req =
                    req("POST", "/auth/login", "172.18.0.5", "{\"email\":\"Manager@Test.com\"}");
            req.addHeader("X-Real-IP", "203.0.113.10");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertThat(res.getStatus()).isEqualTo(200);
        }

        MockHttpServletRequest sameIpThird =
                req("POST", "/auth/login", "172.18.0.5", "{\"email\":\"manager@test.com\"}");
        sameIpThird.addHeader("X-Real-IP", "203.0.113.10");
        MockHttpServletResponse sameIpBlocked = new MockHttpServletResponse();
        filter.doFilter(sameIpThird, sameIpBlocked, new MockFilterChain());
        assertThat(sameIpBlocked.getStatus()).isEqualTo(429);

        // Legitimate manager on another IP is NOT locked out (C-2 fix)
        MockHttpServletRequest otherIpReq =
                req("POST", "/auth/login", "172.18.0.5", "{\"email\":\"manager@test.com\"}");
        otherIpReq.addHeader("X-Real-IP", "203.0.113.99");
        MockHttpServletResponse otherIpRes = new MockHttpServletResponse();
        filter.doFilter(otherIpReq, otherIpRes, new MockFilterChain());
        assertThat(otherIpRes.getStatus()).isEqualTo(200);
    }

    @Test
    void skipsBodyParsingForNonJsonAuthRequests() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        AuthRateLimitFilter filter =
                new AuthRateLimitFilter(true, false, 20, 1, 30, 60, objectMapper, clock);

        MockHttpServletRequest textReq = new MockHttpServletRequest("POST", "/api/auth/login");
        textReq.setContextPath("/api");
        textReq.setServletPath("/auth/login");
        textReq.setRemoteAddr("10.0.0.1");
        textReq.setContentType("text/plain");
        textReq.setContent("{\"email\":\"x@test.com\"}".getBytes(StandardCharsets.UTF_8));
        filter.doFilter(textReq, new MockHttpServletResponse(), new MockFilterChain());

        assertThat(filter.getComboBucketCount()).isZero();
        assertThat(filter.getIpBucketCount()).isEqualTo(1);
    }

    @Test
    void enforcesPerUserRateLimitsOnCommentsReportUsersCreateAndUpload() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        AuthRateLimitFilter filter =
                new AuthRateLimitFilter(true, false, 20, 10, 1, 60, objectMapper, clock);

        UserPrincipal principal =
                new UserPrincipal(UUID.randomUUID(), "m@test.com", "Manager", Role.MANAGER, true);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new UsernamePasswordAuthenticationToken(
                                principal, null, principal.getAuthorities()));

        String reqId = UUID.randomUUID().toString();
        String[][] targets = {
            {"POST", "/requests"},
            {"POST", "/requests/" + reqId + "/upload"},
            {"POST", "/requests/" + reqId + "/comments"},
            {"GET", "/requests/report"},
            {"POST", "/users"}
        };
        for (String[] target : targets) {
            MockHttpServletResponse ok = new MockHttpServletResponse();
            filter.doFilter(req(target[0], target[1], "10.0.0.1", "{}"), ok, new MockFilterChain());
            assertThat(ok.getStatus()).isEqualTo(200);

            MockHttpServletResponse blocked = new MockHttpServletResponse();
            filter.doFilter(
                    req(target[0], target[1], "10.0.0.1", "{}"), blocked, new MockFilterChain());
            assertThat(blocked.getStatus()).isEqualTo(429);
        }
        assertThat(filter.getApiBucketCount()).isEqualTo(5);
    }

    @Test
    void enforcesStrictPerUserRateLimitsOnChangePasswordAndResetPassword() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        // loginComboMaxRequests = 2, apiMaxRequests = 30 -> password endpoints MUST use strict 2
        AuthRateLimitFilter filter =
                new AuthRateLimitFilter(true, false, 20, 2, 30, 60, objectMapper, clock);

        UserPrincipal principal =
                new UserPrincipal(UUID.randomUUID(), "m@test.com", "Manager", Role.MANAGER, true);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new UsernamePasswordAuthenticationToken(
                                principal, null, principal.getAuthorities()));

        String[] passwordPaths = {
            "/auth/change-password", "/users/" + UUID.randomUUID() + "/reset-password"
        };
        for (String path : passwordPaths) {
            for (int i = 0; i < 2; i++) {
                MockHttpServletResponse ok = new MockHttpServletResponse();
                filter.doFilter(req("POST", path, "10.0.0.1", "{}"), ok, new MockFilterChain());
                assertThat(ok.getStatus()).isEqualTo(200);
            }
            MockHttpServletResponse blocked = new MockHttpServletResponse();
            filter.doFilter(req("POST", path, "10.0.0.1", "{}"), blocked, new MockFilterChain());
            assertThat(blocked.getStatus()).isEqualTo(429);
            assertThat(blocked.getHeader("Retry-After")).isEqualTo("60");
        }
        assertThat(filter.getApiBucketCount()).isEqualTo(2);
    }

    private MockHttpServletRequest req(
            String method, String servletPath, String remoteAddr, String json) {
        MockHttpServletRequest req = new MockHttpServletRequest(method, "/api" + servletPath);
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
