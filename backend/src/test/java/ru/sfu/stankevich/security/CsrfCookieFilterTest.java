package ru.sfu.stankevich.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import ru.sfu.stankevich.domain.enums.Role;

class CsrfCookieFilterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void allowsSafeGetRequestsWithoutCsrfToken() throws Exception {
        CsrfCookieFilter filter = new CsrfCookieFilter(true, false, List.of(), objectMapper);
        authenticate();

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
    void rejectsAuthenticatedMutationWithoutOrWithMismatchedXsrfToken() throws Exception {
        CsrfCookieFilter filter = new CsrfCookieFilter(true, false, List.of(), objectMapper);
        authenticate();

        MockHttpServletRequest missingHeader = mutatingRequest("POST", "/requests");
        missingHeader.setCookies(new Cookie(AuthCookieService.XSRF_COOKIE_NAME, "secret-token"));
        MockHttpServletResponse res1 = new MockHttpServletResponse();
        MockFilterChain chain1 = new MockFilterChain();
        filter.doFilter(missingHeader, res1, chain1);
        assertThat(res1.getStatus()).isEqualTo(403);
        assertThat(res1.getContentAsString()).contains("CSRF");
        assertThat(chain1.getRequest()).isNull();

        MockHttpServletRequest mismatch = mutatingRequest("PATCH", "/requests/1");
        mismatch.setCookies(new Cookie(AuthCookieService.XSRF_COOKIE_NAME, "secret-token"));
        mismatch.addHeader(AuthCookieService.XSRF_HEADER_NAME, "wrong-token");
        MockHttpServletResponse res2 = new MockHttpServletResponse();
        filter.doFilter(mismatch, res2, new MockFilterChain());
        assertThat(res2.getStatus()).isEqualTo(403);
    }

    @Test
    void allowsAuthenticatedMutationWithMatchingXsrfTokenAndSameOrigin() throws Exception {
        CsrfCookieFilter filter = new CsrfCookieFilter(true, true, List.of(), objectMapper);
        authenticate();

        MockHttpServletRequest req = mutatingRequest("POST", "/requests");
        req.addHeader(HttpHeaders.HOST, "localhost:5173");
        req.addHeader("X-Forwarded-Proto", "http");
        req.addHeader(HttpHeaders.ORIGIN, "http://localhost:5173");
        req.setCookies(new Cookie(AuthCookieService.XSRF_COOKIE_NAME, "valid-csrf-token"));
        req.addHeader(AuthCookieService.XSRF_HEADER_NAME, "valid-csrf-token");

        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(req, res, chain);

        assertThat(res.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    void validatesOriginEvenOnLoginAndAllowsSameOrCorsOriginWithoutXsrfToken() throws Exception {
        CsrfCookieFilter filter =
                new CsrfCookieFilter(true, false, List.of("https://app.example.com"), objectMapper);

        MockHttpServletRequest evilOrigin = mutatingRequest("POST", "/auth/login");
        evilOrigin.addHeader(HttpHeaders.HOST, "localhost:5173");
        evilOrigin.addHeader(HttpHeaders.ORIGIN, "https://evil.attacker.test");
        MockHttpServletResponse blockedRes = new MockHttpServletResponse();
        filter.doFilter(evilOrigin, blockedRes, new MockFilterChain());
        assertThat(blockedRes.getStatus()).isEqualTo(403);
        assertThat(blockedRes.getContentAsString()).contains("CSRF origin");

        MockHttpServletRequest allowedOrigin = mutatingRequest("POST", "/auth/login");
        allowedOrigin.addHeader(HttpHeaders.ORIGIN, "https://app.example.com");
        MockHttpServletResponse okRes = new MockHttpServletResponse();
        MockFilterChain okChain = new MockFilterChain();
        filter.doFilter(allowedOrigin, okRes, okChain);
        assertThat(okRes.getStatus()).isEqualTo(200);
        assertThat(okChain.getRequest()).isNotNull();
    }

    @Test
    void allowsLoginAndAuthenticatedMutationBehindExternalTlsProxyWithEmptyCors() throws Exception {
        CsrfCookieFilter filter = new CsrfCookieFilter(true, true, List.of(), objectMapper);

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

        authenticate();
        MockHttpServletRequest mutationReq = mutatingRequest("POST", "/requests");
        mutationReq.setScheme("http");
        mutationReq.addHeader(HttpHeaders.HOST, "app.example.com");
        mutationReq.addHeader("X-Forwarded-Proto", "HTTPS, http");
        mutationReq.addHeader(HttpHeaders.ORIGIN, "https://app.example.com:443");
        mutationReq.setCookies(new Cookie(AuthCookieService.XSRF_COOKIE_NAME, "tls-csrf-token"));
        mutationReq.addHeader(AuthCookieService.XSRF_HEADER_NAME, "tls-csrf-token");
        MockHttpServletResponse mutationRes = new MockHttpServletResponse();
        MockFilterChain mutationChain = new MockFilterChain();
        filter.doFilter(mutationReq, mutationRes, mutationChain);
        assertThat(mutationRes.getStatus()).isEqualTo(200);
        assertThat(mutationChain.getRequest()).isNotNull();
    }

    @Test
    void letsUnauthenticatedProtectedMutationPassToSpringSecurityFor401() throws Exception {
        CsrfCookieFilter filter = new CsrfCookieFilter(true, false, List.of(), objectMapper);

        MockHttpServletRequest req = mutatingRequest("DELETE", "/requests/123");
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(req, res, chain);

        assertThat(res.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isNotNull();
    }

    private MockHttpServletRequest mutatingRequest(String method, String servletPath) {
        MockHttpServletRequest req = new MockHttpServletRequest(method, "/api" + servletPath);
        req.setContextPath("/api");
        req.setServletPath(servletPath);
        return req;
    }

    private void authenticate() {
        UserPrincipal principal =
                new UserPrincipal(UUID.randomUUID(), "c@test.com", "Client", Role.CLIENT, true);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new UsernamePasswordAuthenticationToken(
                                principal, null, principal.getAuthorities()));
    }
}
