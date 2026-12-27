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
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import ru.sfu.stankevich.config.AppProperties;
import ru.sfu.stankevich.error.ErrorResponse;

/**
 * CSRF-защита для cookie-сессий:
 *
 * <ol>
 *   <li>Проверка заголовка {@code Origin} (или {@code Referer}) на соответствие same-origin или
 *       {@code app.cors.allowed-origins} для всех мутирующих методов ({@code
 *       POST/PUT/PATCH/DELETE}), включая {@code /auth/login} и {@code /auth/register}.
 *   <li>Double-submit проверка {@code XSRF-TOKEN} cookie vs заголовка {@code X-XSRF-TOKEN} через
 *       {@link MessageDigest#isEqual} для всех аутентифицированных мутирующих запросов.
 * </ol>
 */
@Component
public class CsrfCookieFilter extends OncePerRequestFilter {

    private static final Set<String> MUTATING_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final Set<String> XSRF_EXEMPT_PATHS = Set.of("/auth/login", "/auth/register");

    private final boolean enabled;
    private final boolean trustProxy;
    private final Set<String> allowedOrigins;
    private final ObjectMapper objectMapper;

    @Autowired
    public CsrfCookieFilter(AppProperties properties, ObjectMapper objectMapper) {
        this(
                properties.getCsrf().isEnabled(),
                properties.getRateLimit().isTrustProxy(),
                properties.getCors().getAllowedOrigins(),
                objectMapper);
    }

    CsrfCookieFilter(
            boolean enabled,
            boolean trustProxy,
            List<String> allowedOrigins,
            ObjectMapper objectMapper) {
        this.enabled = enabled;
        this.trustProxy = trustProxy;
        this.allowedOrigins = normalizeAllowedOrigins(allowedOrigins);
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
        if (!XSRF_EXEMPT_PATHS.contains(path)
                && SecurityContextHolder.getContext().getAuthentication() != null) {
            String cookieToken =
                    AuthCookieService.readCookie(request, AuthCookieService.XSRF_COOKIE_NAME);
            String headerToken = request.getHeader(AuthCookieService.XSRF_HEADER_NAME);
            if (!tokensMatch(cookieToken, headerToken)) {
                writeForbidden(response, "Invalid or missing CSRF token");
                return;
            }
        }

        filterChain.doFilter(request, response);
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
                int comma = forwardedProto.indexOf(',');
                String proto =
                        (comma >= 0 ? forwardedProto.substring(0, comma) : forwardedProto)
                                .trim()
                                .toLowerCase(Locale.ROOT);
                if ("http".equals(proto) || "https".equals(proto)) {
                    scheme = proto;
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
