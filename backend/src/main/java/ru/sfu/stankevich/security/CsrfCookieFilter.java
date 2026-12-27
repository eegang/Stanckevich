package ru.sfu.stankevich.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import ru.sfu.stankevich.config.AppProperties;
import ru.sfu.stankevich.error.ErrorResponse;

/**
 * CSRF-защита для cookie-сессий:
 *
 * <ol>
 *   <li>Проверка заголовка {@code Origin} / {@code Referer} (и {@code Sec-Fetch-Site} при их
 *       отсутствии) для всех мутирующих методов ({@code POST/PUT/PATCH/DELETE}).
 *   <li>HMAC-подписанная double-submit проверка {@code XSRF-TOKEN} (или {@code __Host-XSRF-TOKEN})
 *       vs заголовка {@code X-XSRF-TOKEN}, привязанная к {@code (userId, tokenVersion, nonce)}.
 * </ol>
 */
@Component
public class CsrfCookieFilter extends OncePerRequestFilter {

    private static final Set<String> MUTATING_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final Set<String> XSRF_EXEMPT_PATHS = Set.of("/auth/login", "/auth/register");
    private static final Set<String> ALLOWED_FETCH_SITES = Set.of("same-origin", "none");

    private final boolean enabled;
    private final boolean trustProxy;
    private final Set<String> allowedOrigins;
    private final AuthCookieService authCookieService;
    private final JwtService jwtService;
    private final ObjectMapper objectMapper;

    @Autowired
    public CsrfCookieFilter(
            AppProperties properties,
            AuthCookieService authCookieService,
            JwtService jwtService,
            ObjectMapper objectMapper) {
        this(
                properties.getCsrf().isEnabled(),
                properties.getProxy().isTrusted(),
                properties.getCors().getAllowedOrigins(),
                authCookieService,
                jwtService,
                objectMapper);
    }

    CsrfCookieFilter(
            boolean enabled,
            boolean trustProxy,
            List<String> allowedOrigins,
            AuthCookieService authCookieService,
            JwtService jwtService,
            ObjectMapper objectMapper) {
        this.enabled = enabled;
        this.trustProxy = trustProxy;
        this.allowedOrigins = normalizeAllowedOrigins(allowedOrigins);
        this.authCookieService = authCookieService;
        this.jwtService = jwtService;
        this.objectMapper = objectMapper.copy();
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (!enabled || !isMutatingMethod(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }

        if (!isOriginAllowed(request)) {
            writeForbidden(response, "CSRF origin check failed");
            return;
        }

        String path = resolvePath(request);
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        boolean isAuthenticated = auth != null && auth.getPrincipal() instanceof UserPrincipal;

        if (!XSRF_EXEMPT_PATHS.contains(path) && isAuthenticated) {
            UserPrincipal principal = (UserPrincipal) auth.getPrincipal();
            String cookieToken =
                    AuthCookieService.readCookie(request, authCookieService.getXsrfCookieName());
            String headerToken = request.getHeader(AuthCookieService.XSRF_HEADER_NAME);
            if (!tokensMatch(cookieToken, headerToken)) {
                writeForbidden(response, "Invalid or missing CSRF token");
                return;
            }
            int tokenVersion = resolveAuthenticatedTokenVersion(request);
            if (tokenVersion < 0
                    || !authCookieService.verifyCsrfToken(
                            cookieToken, principal.id(), tokenVersion)) {
                writeForbidden(response, "Invalid or expired CSRF token");
                return;
            }
        }

        filterChain.doFilter(request, response);
    }

    private int resolveAuthenticatedTokenVersion(HttpServletRequest request) {
        String sessionToken =
                AuthCookieService.readCookie(request, authCookieService.getSessionCookieName());
        if (sessionToken == null || sessionToken.isBlank()) {
            return -1;
        }
        Optional<JwtService.TokenClaims> claims = jwtService.extractClaims(sessionToken.trim());
        return claims.map(JwtService.TokenClaims::tokenVersion).orElse(-1);
    }

    private boolean isMutatingMethod(String method) {
        return method != null && MUTATING_METHODS.contains(method.toUpperCase(Locale.ROOT));
    }

    private boolean isOriginAllowed(HttpServletRequest request) {
        String rawOrigin = request.getHeader(HttpHeaders.ORIGIN);
        if (rawOrigin == null || rawOrigin.isBlank()) {
            rawOrigin = request.getHeader(HttpHeaders.REFERER);
        }
        if (rawOrigin == null || rawOrigin.isBlank()) {
            // H-6: When Origin & Referer are absent, inspect Sec-Fetch-Site so cross-site browser
            // requests cannot bypass the origin check.
            String fetchSite = request.getHeader("Sec-Fetch-Site");
            if (fetchSite != null && !fetchSite.isBlank()) {
                return ALLOWED_FETCH_SITES.contains(fetchSite.trim().toLowerCase(Locale.ROOT));
            }
            return true;
        }

        String normalizedSource = normalizeOrigin(rawOrigin);
        if (normalizedSource == null) {
            return false;
        }
        if (allowedOrigins.contains(normalizedSource)) {
            return true;
        }

        String expectedSameOrigin = resolveRequestOrigin(request);
        return normalizedSource.equals(expectedSameOrigin);
    }

    private String resolveRequestOrigin(HttpServletRequest request) {
        String scheme = request.getScheme();
        if (trustProxy) {
            String forwardedProto = request.getHeader("X-Forwarded-Proto");
            if (forwardedProto != null && !forwardedProto.isBlank()) {
                // C-1: Take the rightmost entry appended by our trusted proxy, matching
                // AuthRateLimitFilter's rightmost X-Forwarded-For semantics.
                String[] parts = forwardedProto.split(",");
                for (int i = parts.length - 1; i >= 0; i--) {
                    String proto = parts[i].trim().toLowerCase(Locale.ROOT);
                    if ("http".equals(proto) || "https".equals(proto)) {
                        scheme = proto;
                        break;
                    }
                }
            }
        }
        if (scheme == null || scheme.isBlank()) {
            scheme = "http";
        } else {
            scheme = scheme.toLowerCase(Locale.ROOT);
        }

        String hostHeader = request.getHeader(HttpHeaders.HOST);
        if (hostHeader != null && !hostHeader.isBlank()) {
            return normalizeOrigin(scheme + "://" + hostHeader.trim());
        }

        String serverName = request.getServerName();
        int serverPort = request.getServerPort();
        if (serverName == null || serverName.isBlank()) {
            return null;
        }
        return normalizeOrigin(scheme + "://" + serverName + ":" + serverPort);
    }

    private static Set<String> normalizeAllowedOrigins(List<String> rawOrigins) {
        Set<String> normalized = new HashSet<>();
        if (rawOrigins == null) {
            return normalized;
        }
        for (String origin : rawOrigins) {
            String value = normalizeOrigin(origin);
            if (value != null) {
                normalized.add(value);
            }
        }
        return normalized;
    }

    static String normalizeOrigin(String raw) {
        if (raw == null || raw.isBlank() || "null".equalsIgnoreCase(raw.trim())) {
            return null;
        }
        try {
            URI uri = URI.create(raw.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null) {
                return null;
            }
            String lowerScheme = scheme.toLowerCase(Locale.ROOT);
            if (!"http".equals(lowerScheme) && !"https".equals(lowerScheme)) {
                return null;
            }
            int port = uri.getPort();
            int effectivePort = port > 0 ? port : ("https".equals(lowerScheme) ? 443 : 80);
            return lowerScheme + "://" + host.toLowerCase(Locale.ROOT) + ":" + effectivePort;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static boolean tokensMatch(String cookieToken, String headerToken) {
        if (cookieToken == null
                || cookieToken.isBlank()
                || headerToken == null
                || headerToken.isBlank()) {
            return false;
        }
        byte[] cookieBytes = cookieToken.getBytes(StandardCharsets.UTF_8);
        byte[] headerBytes = headerToken.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(cookieBytes, headerBytes);
    }

    private String resolvePath(HttpServletRequest request) {
        String servletPath = request.getServletPath();
        if (servletPath != null && !servletPath.isEmpty()) {
            return servletPath;
        }
        String uri = request.getRequestURI();
        if (uri == null) {
            return "";
        }
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            return uri.substring(contextPath.length());
        }
        return uri;
    }

    private void writeForbidden(HttpServletResponse response, String detail) throws IOException {
        response.setStatus(HttpStatus.FORBIDDEN.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(
                response.getWriter(), ErrorResponse.of(HttpStatus.FORBIDDEN, "forbidden", detail));
    }
}
