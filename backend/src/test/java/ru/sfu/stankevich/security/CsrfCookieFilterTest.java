package ru.sfu.stankevich.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import ru.sfu.stankevich.config.AppProperties;
import ru.sfu.stankevich.domain.enums.Role;

class CsrfCookieFilterTest {

    private static final String SECRET = "stankevich-super-secret-jwt-key-for-unit-tests-256-bit";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private AuthCookieService authCookieService;
    private JwtService jwtService;
    private UUID userId;

    @BeforeEach
    void setUp() {
        AppProperties props = new AppProperties();
        props.getJwt().setSecret(SECRET);
        props.getJwt().setCookieSecure(false);
        props.getJwt().setExpirationMinutes(60);
        this.authCookieService = new AuthCookieService(props);
        this.jwtService = new JwtService(props, new MockEnvironment());
        this.userId = UUID.randomUUID();
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void allowsSafeGetRequestsWithoutCsrfToken() throws Exception {
        CsrfCookieFilter filter = createFilter(false, List.of());
        authenticate(userId);

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/requests");
        req.setContextPath("/api");
        req.setServletPath("/requests");
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, chain);

        assertThat(res.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    void rejectsAuthenticatedMutationWithoutUnsignedOrWrongUserXsrfToken() throws Exception {
        CsrfCookieFilter filter = createFilter(false, List.of());
        authenticate(userId);
        String jwt = jwtService.generateToken(userId, 1);

        // Missing header
        String validCsrf = authCookieService.generateSignedXsrfToken(userId, 1);
        MockHttpServletRequest missingHeader = mutatingRequest("POST", "/requests");
        missingHeader.setCookies(
                new Cookie(authCookieService.getSessionCookieName(), jwt),
                new Cookie(authCookieService.getXsrfCookieName(), validCsrf));
        MockHttpServletResponse res1 = new MockHttpServletResponse();
        filter.doFilter(missingHeader, res1, new MockFilterChain());
        assertThat(res1.getStatus()).isEqualTo(403);

        // Unsigned matching double-submit cookie & header is STILL rejected (H-6 HMAC binding)
        MockHttpServletRequest unsigned = mutatingRequest("POST", "/requests");
        unsigned.setCookies(
                new Cookie(authCookieService.getSessionCookieName(), jwt),
                new Cookie(authCookieService.getXsrfCookieName(), "attacker-fixed-token"));
        unsigned.addHeader(AuthCookieService.XSRF_HEADER_NAME, "attacker-fixed-token");
        MockHttpServletResponse res2 = new MockHttpServletResponse();
        filter.doFilter(unsigned, res2, new MockFilterChain());
        assertThat(res2.getStatus()).isEqualTo(403);
        assertThat(res2.getContentAsString()).contains("expired CSRF");

        // Token bound to another user is rejected
        String otherCsrf = authCookieService.generateSignedXsrfToken(UUID.randomUUID(), 1);
        MockHttpServletRequest otherUser = mutatingRequest("PATCH", "/requests/1");
        otherUser.setCookies(
                new Cookie(authCookieService.getSessionCookieName(), jwt),
                new Cookie(authCookieService.getXsrfCookieName(), otherCsrf));
        otherUser.addHeader(AuthCookieService.XSRF_HEADER_NAME, otherCsrf);
        MockHttpServletResponse res3 = new MockHttpServletResponse();
        filter.doFilter(otherUser, res3, new MockFilterChain());
        assertThat(res3.getStatus()).isEqualTo(403);
    }

    @Test
    void allowsAuthenticatedMutationWithValidSignedXsrfTokenAndRightmostForwardedProto()
            throws Exception {
        CsrfCookieFilter filter = createFilter(true, List.of());
        authenticate(userId);
        String jwt = jwtService.generateToken(userId, 2);
        String csrf = authCookieService.generateSignedXsrfToken(userId, 2);

        // Client spoofed leftmost "http", trusted proxy appended rightmost "https"
        MockHttpServletRequest req = mutatingRequest("POST", "/requests");
        req.setScheme("http");
        req.addHeader(HttpHeaders.HOST, "app.example.com");
        req.addHeader("X-Forwarded-Proto", "http, HTTPS");
        req.addHeader(HttpHeaders.ORIGIN, "https://app.example.com:443");
        req.setCookies(
                new Cookie(authCookieService.getSessionCookieName(), jwt),
                new Cookie(authCookieService.getXsrfCookieName(), csrf));
        req.addHeader(AuthCookieService.XSRF_HEADER_NAME, csrf);

        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(req, res, chain);

        assertThat(res.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isNotNull();

        // Spoofed leftmost "https" cannot trick filter when rightmost trusted proto is "http"
        MockHttpServletRequest spoofedProto = mutatingRequest("POST", "/requests");
        spoofedProto.setScheme("http");
        spoofedProto.addHeader(HttpHeaders.HOST, "app.example.com");
        spoofedProto.addHeader("X-Forwarded-Proto", "https, http");
        spoofedProto.addHeader(HttpHeaders.ORIGIN, "https://app.example.com");
        spoofedProto.setCookies(
                new Cookie(authCookieService.getSessionCookieName(), jwt),
                new Cookie(authCookieService.getXsrfCookieName(), csrf));
        spoofedProto.addHeader(AuthCookieService.XSRF_HEADER_NAME, csrf);

        MockHttpServletResponse blocked = new MockHttpServletResponse();
        filter.doFilter(spoofedProto, blocked, new MockFilterChain());
        assertThat(blocked.getStatus()).isEqualTo(403);
        assertThat(blocked.getContentAsString()).contains("CSRF origin");
    }

    @Test
    void rejectsCrossSiteSecFetchSiteWhenOriginAndRefererAreAbsent() throws Exception {
        CsrfCookieFilter filter = createFilter(false, List.of());

        MockHttpServletRequest crossSite = mutatingRequest("POST", "/auth/login");
        crossSite.addHeader("Sec-Fetch-Site", "cross-site");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(crossSite, res, new MockFilterChain());
        assertThat(res.getStatus()).isEqualTo(403);

        MockHttpServletRequest sameOrigin = mutatingRequest("POST", "/auth/login");
        sameOrigin.addHeader("Sec-Fetch-Site", "same-origin");
        MockHttpServletResponse okRes = new MockHttpServletResponse();
        MockFilterChain okChain = new MockFilterChain();
        filter.doFilter(sameOrigin, okRes, okChain);
        assertThat(okRes.getStatus()).isEqualTo(200);
        assertThat(okChain.getRequest()).isNotNull();
    }

    @Test
    void allowsLoginBehindExternalTlsProxyWithEmptyCorsAndBlocksForeignOrigin() throws Exception {
        CsrfCookieFilter filter = createFilter(true, List.of());

        MockHttpServletRequest loginReq = mutatingRequest("POST", "/auth/login");
        loginReq.setScheme("http");
        loginReq.addHeader(HttpHeaders.HOST, "app.example.com");
        loginReq.addHeader("X-Forwarded-Proto", "https");
        loginReq.addHeader(HttpHeaders.ORIGIN, "https://app.example.com");
        MockHttpServletResponse loginRes = new MockHttpServletResponse();
        MockFilterChain loginChain = new MockFilterChain();
        filter.doFilter(loginReq, loginRes, loginChain);
        assertThat(loginRes.getStatus()).isEqualTo(200);
        assertThat(loginChain.getRequest()).isNotNull();

        MockHttpServletRequest evilOrigin = mutatingRequest("POST", "/auth/login");
        evilOrigin.addHeader(HttpHeaders.HOST, "app.example.com");
        evilOrigin.addHeader(HttpHeaders.ORIGIN, "https://evil.attacker.test");
        MockHttpServletResponse blocked = new MockHttpServletResponse();
        filter.doFilter(evilOrigin, blocked, new MockFilterChain());
        assertThat(blocked.getStatus()).isEqualTo(403);
    }

    @Test
    void letsUnauthenticatedLogoutPassSoServerCanClearCookies() throws Exception {
        CsrfCookieFilter filter = createFilter(false, List.of());

        MockHttpServletRequest req = mutatingRequest("POST", "/auth/logout");
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(req, res, chain);

        assertThat(res.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isNotNull();
    }

    private CsrfCookieFilter createFilter(boolean trustProxy, List<String> allowedOrigins) {
        return new CsrfCookieFilter(
                true, trustProxy, allowedOrigins, authCookieService, jwtService, objectMapper);
    }

    private MockHttpServletRequest mutatingRequest(String method, String servletPath) {
        MockHttpServletRequest req = new MockHttpServletRequest(method, "/api" + servletPath);
        req.setContextPath("/api");
        req.setServletPath(servletPath);
        return req;
    }

    private void authenticate(UUID id) {
        UserPrincipal principal = new UserPrincipal(id, "c@test.com", "Client", Role.CLIENT, true);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new UsernamePasswordAuthenticationToken(
                                principal, null, principal.getAuthorities()));
    }
}
