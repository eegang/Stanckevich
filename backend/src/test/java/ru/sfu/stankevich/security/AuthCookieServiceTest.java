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

    private static final String SECRET = "stankevich-super-secret-jwt-key-for-unit-tests-256-bit";

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void usesHostPrefixInSecureModeAndSignsCsrfTokenBoundToUserAndVersion() {
        AppProperties props = new AppProperties();
        props.getJwt().setSecret(SECRET);
        props.getJwt().setCookieSecure(true);
        props.getJwt().setExpirationMinutes(120);

        AuthCookieService service = new AuthCookieService(props);
        UUID userId = UUID.randomUUID();
        UUID otherUserId = UUID.randomUUID();

        assertThat(service.getSessionCookieName()).isEqualTo("__Host-stankevich_session");
        assertThat(service.getXsrfCookieName()).isEqualTo("__Host-XSRF-TOKEN");

        ResponseCookie session = service.buildSessionCookie("jwt-value");
        assertThat(session.getName()).isEqualTo("__Host-stankevich_session");
        assertThat(session.isHttpOnly()).isTrue();
        assertThat(session.isSecure()).isTrue();
        assertThat(session.getSameSite()).isEqualTo("Strict");
        assertThat(session.getPath()).isEqualTo("/");
        assertThat(session.getMaxAge().getSeconds()).isEqualTo(7200);

        String xsrfToken = service.generateSignedXsrfToken(userId, 2);
        assertThat(service.verifyCsrfToken(xsrfToken, userId, 2)).isTrue();
        assertThat(service.verifyCsrfToken(xsrfToken, userId, 3)).isFalse();
        assertThat(service.verifyCsrfToken(xsrfToken, otherUserId, 2)).isFalse();
        assertThat(service.verifyCsrfToken("unsigned-random-token", userId, 2)).isFalse();
        assertThat(service.verifyCsrfToken(xsrfToken + "x", userId, 2)).isFalse();

        ResponseCookie xsrf = service.buildXsrfCookie(xsrfToken);
        assertThat(xsrf.getName()).isEqualTo("__Host-XSRF-TOKEN");
        assertThat(xsrf.isHttpOnly()).isFalse();
        assertThat(xsrf.isSecure()).isTrue();
        assertThat(xsrf.getSameSite()).isEqualTo("Strict");
        assertThat(xsrf.getPath()).isEqualTo("/");

        MockHttpServletResponse res = new MockHttpServletResponse();
        service.addAuthCookies(res, userId, 2, "jwt-value");
        List<String> setCookies = res.getHeaders(HttpHeaders.SET_COOKIE);
        assertThat(setCookies).hasSize(2);
        assertThat(setCookies.get(0)).contains("__Host-stankevich_session=jwt-value", "HttpOnly");
        assertThat(setCookies.get(1)).contains("__Host-XSRF-TOKEN=");

        MockHttpServletResponse clearRes = new MockHttpServletResponse();
        service.clearAuthCookies(clearRes);
        assertThat(clearRes.getHeaders(HttpHeaders.SET_COOKIE))
                .hasSize(2)
                .allSatisfy(header -> assertThat(header).contains("Max-Age=0"));
    }

    @Test
    void ensureSignedXsrfCookieReissuesWhenMissingOrInvalid() {
        AppProperties props = new AppProperties();
        props.getJwt().setSecret(SECRET);
        props.getJwt().setCookieSecure(false);
        AuthCookieService service = new AuthCookieService(props);
        UUID userId = UUID.randomUUID();

        assertThat(service.getSessionCookieName()).isEqualTo("stankevich_session");
        assertThat(service.getXsrfCookieName()).isEqualTo("XSRF-TOKEN");

        MockHttpServletRequest noCookieReq = new MockHttpServletRequest();
        MockHttpServletResponse res1 = new MockHttpServletResponse();
        service.ensureSignedXsrfCookie(noCookieReq, res1, userId, 0);
        assertThat(res1.getHeaders(HttpHeaders.SET_COOKIE)).hasSize(1);

        MockHttpServletRequest tamperedReq = new MockHttpServletRequest();
        tamperedReq.setCookies(new Cookie(AuthCookieService.XSRF_COOKIE_NAME, "unsigned-old"));
        MockHttpServletResponse res2 = new MockHttpServletResponse();
        service.ensureSignedXsrfCookie(tamperedReq, res2, userId, 0);
        assertThat(res2.getHeaders(HttpHeaders.SET_COOKIE)).hasSize(1);

        String valid = service.generateSignedXsrfToken(userId, 0);
        MockHttpServletRequest validReq = new MockHttpServletRequest();
        validReq.setCookies(new Cookie(AuthCookieService.XSRF_COOKIE_NAME, valid));
        MockHttpServletResponse res3 = new MockHttpServletResponse();
        service.ensureSignedXsrfCookie(validReq, res3, userId, 0);
        assertThat(res3.getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
    }

    @Test
    void jwtAuthFilterAcceptsOnlyActiveSessionCookieNameAndRejectsBearerOrRevokedVersion()
            throws Exception {
        AppProperties props = new AppProperties();
        props.getJwt().setSecret(SECRET);
        props.getJwt().setCookieSecure(true);
        props.getJwt().setExpirationMinutes(60);
        JwtService jwtService = new JwtService(props, new MockEnvironment());
        AuthCookieService cookieService = new AuthCookieService(props);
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

        JwtAuthFilter filter = new JwtAuthFilter(jwtService, userRepository, cookieService);

        String validToken = jwtService.generateToken(userId, 2);

        // 1. Authorization: Bearer ignored
        MockHttpServletRequest bearerReq = new MockHttpServletRequest("GET", "/api/auth/me");
        bearerReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + validToken);
        filter.doFilter(bearerReq, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();

        // 2. Non-__Host- cookie ignored when cookieSecure=true
        MockHttpServletRequest plainCookieReq = new MockHttpServletRequest("GET", "/api/auth/me");
        plainCookieReq.setCookies(new Cookie("stankevich_session", validToken));
        filter.doFilter(plainCookieReq, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();

        // 3. Revoked token version rejected
        String revokedToken = jwtService.generateToken(userId, 1);
        MockHttpServletRequest revokedReq = new MockHttpServletRequest("GET", "/api/auth/me");
        revokedReq.setCookies(new Cookie("__Host-stankevich_session", revokedToken));
        filter.doFilter(revokedReq, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();

        // 4. Valid __Host-stankevich_session authenticates user
        MockHttpServletRequest validReq = new MockHttpServletRequest("GET", "/api/auth/me");
        validReq.setCookies(new Cookie("__Host-stankevich_session", validToken));
        filter.doFilter(validReq, new MockHttpServletResponse(), new MockFilterChain());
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
