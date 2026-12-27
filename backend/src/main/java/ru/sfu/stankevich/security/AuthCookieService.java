package ru.sfu.stankevich.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import ru.sfu.stankevich.config.AppProperties;

/**
 * Управляет HTTP-cookie для аутентификации ({@code stankevich_session}, {@code HttpOnly}) и
 * double-submit CSRF-защиты ({@code XSRF-TOKEN}).
 */
@Component
public final class AuthCookieService {

    public static final String DEFAULT_SESSION_COOKIE_NAME = "stankevich_session";
    public static final String XSRF_COOKIE_NAME = "XSRF-TOKEN";
    public static final String XSRF_HEADER_NAME = "X-XSRF-TOKEN";

    private static final String SESSION_COOKIE_PATH = "/api";
    private static final String XSRF_COOKIE_PATH = "/";
    private static final int XSRF_TOKEN_BYTES = 32;

    private final String sessionCookieName;
    private final boolean cookieSecure;
    private final long maxAgeSeconds;

    public AuthCookieService(AppProperties properties) {
        AppProperties.Jwt jwt = properties.getJwt();
        String configuredName = jwt.getCookieName();
        this.sessionCookieName =
                configuredName != null && !configuredName.isBlank()
                        ? configuredName.trim()
                        : DEFAULT_SESSION_COOKIE_NAME;
        this.cookieSecure = jwt.isCookieSecure();
        this.maxAgeSeconds = Math.max(60L, jwt.getExpirationMinutes() * 60L);
    }

    public String getSessionCookieName() {
        return sessionCookieName;
    }

    public ResponseCookie buildSessionCookie(String jwtToken) {
        return ResponseCookie.from(sessionCookieName, jwtToken)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Strict")
                .path(SESSION_COOKIE_PATH)
                .maxAge(Duration.ofSeconds(maxAgeSeconds))
                .build();
    }

    public ResponseCookie clearSessionCookie() {
        return ResponseCookie.from(sessionCookieName, "")
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Strict")
                .path(SESSION_COOKIE_PATH)
                .maxAge(Duration.ZERO)
                .build();
    }

    public ResponseCookie buildXsrfCookie(String xsrfToken) {
        return ResponseCookie.from(XSRF_COOKIE_NAME, xsrfToken)
                .httpOnly(false)
                .secure(cookieSecure)
                .sameSite("Strict")
                .path(XSRF_COOKIE_PATH)
                .maxAge(Duration.ofSeconds(maxAgeSeconds))
                .build();
    }

    public ResponseCookie clearXsrfCookie() {
        return ResponseCookie.from(XSRF_COOKIE_NAME, "")
                .httpOnly(false)
                .secure(cookieSecure)
                .sameSite("Strict")
                .path(XSRF_COOKIE_PATH)
                .maxAge(Duration.ZERO)
                .build();
    }

    public String generateXsrfToken() {
        byte[] bytes = new byte[XSRF_TOKEN_BYTES];
        RandomHolder.INSTANCE.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public void addAuthCookies(HttpServletResponse response, String jwtToken) {
        response.addHeader(HttpHeaders.SET_COOKIE, buildSessionCookie(jwtToken).toString());
        response.addHeader(HttpHeaders.SET_COOKIE, buildXsrfCookie(generateXsrfToken()).toString());
    }

    public void ensureXsrfCookie(HttpServletRequest request, HttpServletResponse response) {
        String existing = readCookie(request, XSRF_COOKIE_NAME);
        if (existing == null || existing.isBlank()) {
            response.addHeader(
                    HttpHeaders.SET_COOKIE, buildXsrfCookie(generateXsrfToken()).toString());
        }
    }

    public void clearAuthCookies(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, clearSessionCookie().toString());
        response.addHeader(HttpHeaders.SET_COOKIE, clearXsrfCookie().toString());
    }

    public static String readCookie(HttpServletRequest request, String cookieName) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null || cookieName == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (cookieName.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    private static final class RandomHolder {
        private static final SecureRandom INSTANCE = new SecureRandom();
    }
}
