package ru.sfu.stankevich.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import ru.sfu.stankevich.config.AppProperties;

/**
 * Управляет HTTP-cookie для аутентификации ({@code __Host-stankevich_session} в HTTPS-режиме /
 * {@code stankevich_session} в HTTP dev) и HMAC-подписанной double-submit CSRF-защиты ({@code
 * __Host-XSRF-TOKEN} / {@code XSRF-TOKEN}).
 */
@Component
public final class AuthCookieService {

    public static final String DEFAULT_SESSION_COOKIE_NAME = "stankevich_session";
    public static final String HOST_SESSION_COOKIE_NAME = "__Host-stankevich_session";
    public static final String XSRF_COOKIE_NAME = "XSRF-TOKEN";
    public static final String HOST_XSRF_COOKIE_NAME = "__Host-XSRF-TOKEN";
    public static final String XSRF_HEADER_NAME = "X-XSRF-TOKEN";

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final byte[] CSRF_KEY_LABEL =
            "stankevich-csrf-key-v1".getBytes(StandardCharsets.UTF_8);
    private static final int XSRF_NONCE_BYTES = 24;

    private final String sessionCookieName;
    private final String xsrfCookieName;
    private final String sessionCookiePath;
    private final boolean cookieSecure;
    private final long maxAgeSeconds;
    private final byte[] csrfSigningKey;

    public AuthCookieService(AppProperties properties) {
        AppProperties.Jwt jwt = properties.getJwt();
        this.cookieSecure = jwt.isCookieSecure();
        if (this.cookieSecure) {
            this.sessionCookieName = HOST_SESSION_COOKIE_NAME;
            this.xsrfCookieName = HOST_XSRF_COOKIE_NAME;
            // RFC 6265bis: __Host- cookies MUST have Path=/, Secure, and no Domain attribute.
            this.sessionCookiePath = "/";
        } else {
            String configuredName = jwt.getCookieName();
            this.sessionCookieName =
                    configuredName != null && !configuredName.isBlank()
                            ? configuredName.trim()
                            : DEFAULT_SESSION_COOKIE_NAME;
            this.xsrfCookieName = XSRF_COOKIE_NAME;
            this.sessionCookiePath = "/api";
        }
        this.maxAgeSeconds = Math.max(60L, jwt.getExpirationMinutes() * 60L);
        this.csrfSigningKey = deriveCsrfKey(jwt.getSecret());
    }

    public String getSessionCookieName() {
        return sessionCookieName;
    }

    public String getXsrfCookieName() {
        return xsrfCookieName;
    }

    public boolean isCookieSecure() {
        return cookieSecure;
    }

    public ResponseCookie buildSessionCookie(String jwtToken) {
        return ResponseCookie.from(sessionCookieName, jwtToken)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Strict")
                .path(sessionCookiePath)
                .maxAge(Duration.ofSeconds(maxAgeSeconds))
                .build();
    }

    public ResponseCookie clearSessionCookie() {
        return ResponseCookie.from(sessionCookieName, "")
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Strict")
                .path(sessionCookiePath)
                .maxAge(Duration.ZERO)
                .build();
    }

    public ResponseCookie buildXsrfCookie(String xsrfToken) {
        return ResponseCookie.from(xsrfCookieName, xsrfToken)
                .httpOnly(false)
                .secure(cookieSecure)
                .sameSite("Strict")
                .path("/")
                .maxAge(Duration.ofSeconds(maxAgeSeconds))
                .build();
    }

    public ResponseCookie clearXsrfCookie() {
        return ResponseCookie.from(xsrfCookieName, "")
                .httpOnly(false)
                .secure(cookieSecure)
                .sameSite("Strict")
                .path("/")
                .maxAge(Duration.ZERO)
                .build();
    }

    public String generateSignedXsrfToken(UUID userId, int tokenVersion) {
        byte[] nonceBytes = new byte[XSRF_NONCE_BYTES];
        RandomHolder.INSTANCE.nextBytes(nonceBytes);
        String nonce = Base64.getUrlEncoder().withoutPadding().encodeToString(nonceBytes);
        String signature = computeSignature(userId, tokenVersion, nonce);
        return nonce + "." + signature;
    }

    public boolean verifyCsrfToken(String token, UUID userId, int tokenVersion) {
        if (token == null || token.isBlank() || userId == null || tokenVersion < 0) {
            return false;
        }
        int dot = token.indexOf('.');
        if (dot <= 0 || dot >= token.length() - 1 || token.indexOf('.', dot + 1) >= 0) {
            return false;
        }
        String nonce = token.substring(0, dot);
        String providedSig = token.substring(dot + 1);
        String expectedSig = computeSignature(userId, tokenVersion, nonce);
        return MessageDigest.isEqual(
                providedSig.getBytes(StandardCharsets.UTF_8),
                expectedSig.getBytes(StandardCharsets.UTF_8));
    }

    public void addAuthCookies(
            HttpServletResponse response, UUID userId, int tokenVersion, String jwtToken) {
        response.addHeader(HttpHeaders.SET_COOKIE, buildSessionCookie(jwtToken).toString());
        response.addHeader(
                HttpHeaders.SET_COOKIE,
                buildXsrfCookie(generateSignedXsrfToken(userId, tokenVersion)).toString());
    }

    public void ensureSignedXsrfCookie(
            HttpServletRequest request,
            HttpServletResponse response,
            UUID userId,
            int tokenVersion) {
        String existing = readCookie(request, xsrfCookieName);
        if (!verifyCsrfToken(existing, userId, tokenVersion)) {
            response.addHeader(
                    HttpHeaders.SET_COOKIE,
                    buildXsrfCookie(generateSignedXsrfToken(userId, tokenVersion)).toString());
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

    private String computeSignature(UUID userId, int tokenVersion, String nonce) {
        String payload = userId + ":" + tokenVersion + ":" + nonce;
        byte[] digest = hmacSha256(csrfSigningKey, payload.getBytes(StandardCharsets.UTF_8));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
    }

    private static byte[] deriveCsrfKey(String jwtSecret) {
        if (jwtSecret != null && !jwtSecret.isBlank()) {
            return hmacSha256(jwtSecret.trim().getBytes(StandardCharsets.UTF_8), CSRF_KEY_LABEL);
        }
        byte[] ephemeral = new byte[32];
        RandomHolder.INSTANCE.nextBytes(ephemeral);
        return ephemeral;
    }

    private static byte[] hmacSha256(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(key, HMAC_ALGORITHM));
            return mac.doFinal(data);
        } catch (NoSuchAlgorithmException | InvalidKeyException ex) {
            throw new IllegalStateException("Failed to compute CSRF HMAC", ex);
        }
    }

    private static final class RandomHolder {
        private static final SecureRandom INSTANCE = new SecureRandom();
    }
}
