package ru.sfu.stankevich.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import ru.sfu.stankevich.config.AppProperties;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.repository.UserRepository;

class AuthCookieServiceTest {

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void buildsAndClearsStrictHttpOnlySessionAndXsrfCookies() {
        AppProperties props = new AppProperties();
        props.getJwt().setCookieName("stankevich_session");
        props.getJwt().setCookieSecure(true);
        props.getJwt().setExpirationMinutes(120);

        AuthCookieService service = new AuthCookieService(props);

        ResponseCookie session = service.buildSessionCookie("jwt-value");
        assertThat(session.getName()).isEqualTo("stankevich_session");
        assertThat(session.isHttpOnly()).isTrue();
        assertThat(session.isSecure()).isTrue();
        assertThat(session.getSameSite()).isEqualTo("Strict");
        assertThat(session.getPath()).isEqualTo("/api");
        assertThat(session.getMaxAge().getSeconds()).isEqualTo(7200);

        ResponseCookie xsrf = service.buildXsrfCookie(service.generateXsrfToken());
        assertThat(xsrf.getName()).isEqualTo("XSRF-TOKEN");
        assertThat(xsrf.isHttpOnly()).isFalse();
        assertThat(xsrf.isSecure()).isTrue();
        assertThat(xsrf.getSameSite()).isEqualTo("Strict");
        assertThat(xsrf.getPath()).isEqualTo("/");
        assertThat(xsrf.getValue()).hasSizeGreaterThanOrEqualTo(32);

        MockHttpServletResponse res = new MockHttpServletResponse();
        service.addAuthCookies(res, "jwt-value");
        List<String> setCookies = res.getHeaders(HttpHeaders.SET_COOKIE);
        assertThat(setCookies).hasSize(2);
        assertThat(setCookies.get(0)).contains("stankevich_session=jwt-value", "HttpOnly");
        assertThat(setCookies.get(1)).contains("XSRF-TOKEN=");

        MockHttpServletResponse clearRes = new MockHttpServletResponse();
        service.clearAuthCookies(clearRes);
        assertThat(clearRes.getHeaders(HttpHeaders.SET_COOKIE))
                .hasSize(2)
                .allSatisfy(header -> assertThat(header).contains("Max-Age=0"));
    }

    @Test
    void ensureXsrfCookieSetsOnlyWhenMissing() {
        AppProperties props = new AppProperties();
        AuthCookieService service = new AuthCookieService(props);

        MockHttpServletRequest noCookieReq = new MockHttpServletRequest();
        MockHttpServletResponse res1 = new MockHttpServletResponse();
        service.ensureXsrfCookie(noCookieReq, res1);
        assertThat(res1.getHeaders(HttpHeaders.SET_COOKIE)).hasSize(1);

        MockHttpServletRequest hasCookieReq = new MockHttpServletRequest();
        hasCookieReq.setCookies(new Cookie(AuthCookieService.XSRF_COOKIE_NAME, "existing"));
        MockHttpServletResponse res2 = new MockHttpServletResponse();
        service.ensureXsrfCookie(hasCookieReq, res2);
        assertThat(res2.getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
    }

    @Test
    void jwtAuthFilterAcceptsOnlyValidSessionCookieAndRejectsBearerOrRevokedVersion()
            throws Exception {
        AppProperties props = new AppProperties();
        props.getJwt().setSecret("stankevich-super-secret-jwt-key-for-unit-tests-256-bit");
        props.getJwt().setExpirationMinutes(60);
        JwtService jwtService = new JwtService(props, new MockEnvironment());
        UserRepository userRepository = mock(UserRepository.class);

        UUID userId = UUID.randomUUID();
        User user = new User();
        user.setId(userId);
        user.setEmail("u@test.com");
        user.setFullName("User");
        user.setRole(Role.CLIENT);
        user.setActive(true);
        user.setTokenVersion(2);
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));

        JwtAuthFilter filter = new JwtAuthFilter(jwtService, userRepository, props);

        // 1. Authorization: Bearer header is strictly ignored
        String validToken = jwtService.generateToken(userId, 2);
        MockHttpServletRequest bearerReq = new MockHttpServletRequest("GET", "/api/auth/me");
        bearerReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + validToken);
        filter.doFilter(bearerReq, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();

        // 2. Revoked token version in cookie is rejected
        String revokedToken = jwtService.generateToken(userId, 1);
        MockHttpServletRequest revokedReq = new MockHttpServletRequest("GET", "/api/auth/me");
        revokedReq.setCookies(new Cookie("stankevich_session", revokedToken));
        filter.doFilter(revokedReq, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();

        // 3. Matching token version in HttpOnly session cookie authenticates user
        MockHttpServletRequest validCookieReq = new MockHttpServletRequest("GET", "/api/auth/me");
        validCookieReq.setCookies(new Cookie("stankevich_session", validToken));
        filter.doFilter(validCookieReq, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
        assertThat(
                        ((UserPrincipal)
                                        SecurityContextHolder.getContext()
                                                .getAuthentication()
                                                .getPrincipal())
                                .id())
                .isEqualTo(userId);
    }
}
