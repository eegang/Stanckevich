package ru.sfu.stankevich.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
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
 * Ограничитель частоты запросов с раздельными ограниченными LRU-таблицами:
 *
 * <ul>
 *   <li>Per-IP лимит на {@code POST /auth/login} и {@code POST /auth/register}.
 *   <li>Per-(IP + email) лимит на {@code POST /auth/login} и {@code POST /auth/register} (исключает
 *       целевой cross-IP lockout учётных записей).
 *   <li>Per-user лимит на {@code POST /requests}, {@code POST /requests/{id}/upload}, {@code POST
 *       /requests/{id}/comments}, {@code GET /requests/report} и {@code POST /users}.
 *   <li>Вытесняет самые старые записи при достижении лимита таблицы (LRU), а не блокирует весь
 *       сервис (fail-closed).
 * </ul>
 */
@Component
public class AuthRateLimitFilter extends OncePerRequestFilter {

    private static final Set<String> AUTH_PATHS = Set.of("/auth/login", "/auth/register");
    private static final int MAX_IP_BUCKETS = 10_000;
    private static final int MAX_COMBO_BUCKETS = 20_000;
    private static final int MAX_API_BUCKETS = 10_000;
    private static final int MAX_AUTH_BODY_BYTES = 64 * 1024;
    private static final Pattern SAFE_IP_PATTERN = Pattern.compile("^[0-9a-fA-F:.]{3,45}$");

    private final boolean enabled;
    private final boolean trustProxy;
    private final int maxRequests;
    private final int loginComboMaxRequests;
    private final int apiMaxRequests;
    private final long windowSeconds;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    private final BoundedLruCounterMap ipBuckets;
    private final BoundedLruCounterMap loginComboBuckets;
    private final BoundedLruCounterMap apiUserBuckets;

    @Autowired
    public AuthRateLimitFilter(AppProperties properties, ObjectMapper objectMapper) {
        this(
                properties.getRateLimit().isEnabled(),
                properties.getProxy().isTrusted(),
                properties.getRateLimit().getMaxRequests(),
                properties.getRateLimit().getLoginFailureMax(),
                properties.getRateLimit().getApiMaxRequests(),
                properties.getRateLimit().getWindowSeconds(),
                objectMapper,
                Clock.systemUTC());
    }

    AuthRateLimitFilter(
            boolean enabled,
            boolean trustProxy,
            int maxRequests,
            int loginComboMaxRequests,
            int apiMaxRequests,
            long windowSeconds,
            ObjectMapper objectMapper,
            Clock clock) {
        this.enabled = enabled;
        this.trustProxy = trustProxy;
        this.maxRequests = Math.max(1, maxRequests);
        this.loginComboMaxRequests = Math.max(1, loginComboMaxRequests);
        this.apiMaxRequests = Math.max(1, apiMaxRequests);
        this.windowSeconds = Math.max(1L, windowSeconds);
        this.objectMapper = objectMapper.copy();
        this.clock = clock;
        this.ipBuckets = new BoundedLruCounterMap(MAX_IP_BUCKETS);
        this.loginComboBuckets = new BoundedLruCounterMap(MAX_COMBO_BUCKETS);
        this.apiUserBuckets = new BoundedLruCounterMap(MAX_API_BUCKETS);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (!enabled) {
            filterChain.doFilter(request, response);
            return;
        }

        String method = request.getMethod();
        String path = resolvePath(request);
        long now = clock.instant().getEpochSecond();

        if ("POST".equalsIgnoreCase(method) && AUTH_PATHS.contains(path)) {
            handleAuthRateLimit(request, response, filterChain, path, now);
            return;
        }

        String strictPasswordGroup = resolvePasswordRateLimitGroup(method, path);
        if (strictPasswordGroup != null) {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getPrincipal() instanceof UserPrincipal principal) {
                String userKey = strictPasswordGroup + ":" + principal.id();
                long retryAfter =
                        apiUserBuckets.checkAndIncrement(
                                userKey, loginComboMaxRequests, now, windowSeconds);
                if (retryAfter > 0) {
                    writeRateLimitExceeded(response, retryAfter);
                    return;
                }
            }
            filterChain.doFilter(request, response);
            return;
        }

        String apiGroup = resolveApiRateLimitGroup(method, path);
        if (apiGroup != null) {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getPrincipal() instanceof UserPrincipal principal) {
                String userKey = apiGroup + ":" + principal.id();
                long retryAfter =
                        apiUserBuckets.checkAndIncrement(
                                userKey, apiMaxRequests, now, windowSeconds);
                if (retryAfter > 0) {
                    writeRateLimitExceeded(response, retryAfter);
                    return;
                }
            }
        }

        filterChain.doFilter(request, response);
    }

    private void handleAuthRateLimit(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain,
            String path,
            long now)
            throws ServletException, IOException {
        String clientIp = resolveClientIp(request);
        String ipKey = path + ":" + clientIp;
        long ipRetry = ipBuckets.checkAndIncrement(ipKey, maxRequests, now, windowSeconds);
        if (ipRetry > 0) {
            writeRateLimitExceeded(response, ipRetry);
            return;
        }

        if (!isJsonContentType(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        byte[] bodyBytes = readLimitedBody(request);
        if (bodyBytes == null) {
            writePayloadTooLarge(response);
            return;
        }

        String email = extractNormalizedEmail(bodyBytes);
        if (email != null) {
            // Key by (path, clientIp, email) so attackers on other IPs cannot lock out a user's
            // account across the whole system.
            String comboKey = path + ":" + clientIp + ":" + email;
            long comboRetry =
                    loginComboBuckets.checkAndIncrement(
                            comboKey, loginComboMaxRequests, now, windowSeconds);
            if (comboRetry > 0) {
                writeRateLimitExceeded(response, comboRetry);
                return;
            }
        }

        filterChain.doFilter(new CachedBodyHttpServletRequest(request, bodyBytes), response);
    }

    int getIpBucketCount() {
        return ipBuckets.size();
    }

    int getComboBucketCount() {
        return loginComboBuckets.size();
    }

    int getApiBucketCount() {
        return apiUserBuckets.size();
    }

    String resolveClientIp(HttpServletRequest request) {
        if (trustProxy) {
            String realIp = request.getHeader("X-Real-IP");
            if (isValidIpLiteral(realIp)) {
                return realIp.trim();
            }
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                // Take the rightmost entry appended by our trusted reverse proxy, never the
                // attacker-controlled leftmost entry.
                String[] parts = forwarded.split(",");
                for (int i = parts.length - 1; i >= 0; i--) {
                    String candidate = parts[i].trim();
                    if (isValidIpLiteral(candidate)) {
                        return candidate;
                    }
                }
            }
        }
        String remoteAddr = request.getRemoteAddr();
        return remoteAddr != null && !remoteAddr.isBlank() ? remoteAddr.trim() : "unknown";
    }

    private static boolean isValidIpLiteral(String candidate) {
        return candidate != null && SAFE_IP_PATTERN.matcher(candidate.trim()).matches();
    }

    private static boolean isJsonContentType(HttpServletRequest request) {
        String contentType = request.getContentType();
        if (contentType == null) {
            return false;
        }
        int semicolon = contentType.indexOf(';');
        String base =
                (semicolon >= 0 ? contentType.substring(0, semicolon) : contentType)
                        .trim()
                        .toLowerCase(Locale.ROOT);
        return MediaType.APPLICATION_JSON_VALUE.equals(base);
    }

    private static String resolvePasswordRateLimitGroup(String method, String path) {
        if (!"POST".equalsIgnoreCase(method)) {
            return null;
        }
        if ("/auth/change-password".equals(path)) {
            return "auth_change_password";
        }
        if (path.startsWith("/users/") && path.endsWith("/reset-password")) {
            return "users_reset_password";
        }
        return null;
    }

    private static String resolveApiRateLimitGroup(String method, String path) {
        if ("POST".equalsIgnoreCase(method)) {
            if ("/requests".equals(path)) {
                return "requests_create";
            }
            if (path.startsWith("/requests/") && path.endsWith("/upload")) {
                return "requests_upload";
            }
            if (path.startsWith("/requests/") && path.endsWith("/comments")) {
                return "comments_create";
            }
            if ("/users".equals(path)) {
                return "users_create";
            }
        } else if ("GET".equalsIgnoreCase(method) && "/requests/report".equals(path)) {
            return "report_get";
        }
        return null;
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

    private byte[] readLimitedBody(HttpServletRequest request) throws IOException {
        try (InputStream in = request.getInputStream();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[1024];
            int total = 0;
            int read;
            while ((read = in.read(buf)) != -1) {
                total += read;
                if (total > MAX_AUTH_BODY_BYTES) {
                    return null;
                }
                out.write(buf, 0, read);
            }
            return out.toByteArray();
        }
    }

    private String extractNormalizedEmail(byte[] bodyBytes) {
        if (bodyBytes.length == 0) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(bodyBytes);
            if (root != null && root.has("email") && root.get("email").isTextual()) {
                String email = root.get("email").asText().trim().toLowerCase(Locale.ROOT);
                if (!email.isEmpty() && email.length() <= 255) {
                    return email;
                }
            }
        } catch (IOException ignored) {
            // Invalid JSON will be rejected downstream by Spring MVC with 400 Bad Request.
        }
        return null;
    }

    private void writeRateLimitExceeded(HttpServletResponse response, long retryAfterSeconds)
            throws IOException {
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(
                response.getWriter(),
                ErrorResponse.of(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "too-many-requests",
                        "Too many requests. Please try again later."));
    }

    private void writePayloadTooLarge(HttpServletResponse response) throws IOException {
        response.setStatus(HttpStatus.PAYLOAD_TOO_LARGE.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(
                response.getWriter(),
                ErrorResponse.of(
                        HttpStatus.PAYLOAD_TOO_LARGE,
                        "payload-too-large",
                        "Request body is too large"));
    }

    private record WindowCounter(long windowStart, int count) {}

    /** Thread-safe bounded LRU counter map that evicts least-recently-used entries on cap. */
    private static final class BoundedLruCounterMap {

        private final int maxEntries;
        private final LinkedHashMap<String, WindowCounter> entries;

        BoundedLruCounterMap(int maxEntries) {
            this.maxEntries = maxEntries;
            this.entries =
                    new LinkedHashMap<>(64, 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(
                                Map.Entry<String, WindowCounter> eldest) {
                            return super.size() > BoundedLruCounterMap.this.maxEntries;
                        }
                    };
        }

        synchronized long checkAndIncrement(String key, int limit, long now, long windowSeconds) {
            WindowCounter existing = entries.get(key);
            WindowCounter updated;
            if (existing == null || now - existing.windowStart >= windowSeconds) {
                updated = new WindowCounter(now, 1);
            } else {
                updated = new WindowCounter(existing.windowStart, existing.count + 1);
            }
            entries.put(key, updated);
            if (updated.count > limit) {
                return Math.max(1L, windowSeconds - (now - updated.windowStart));
            }
            return 0L;
        }

        synchronized int size() {
            return entries.size();
        }
    }

    private static final class CachedBodyHttpServletRequest extends HttpServletRequestWrapper {

        private final byte[] cachedBody;

        CachedBodyHttpServletRequest(HttpServletRequest request, byte[] cachedBody) {
            super(request);
            this.cachedBody = cachedBody;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream inputStream = new ByteArrayInputStream(cachedBody);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return inputStream.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener readListener) {
                    // Synchronous blocking IO only.
                }

                @Override
                public int read() {
                    return inputStream.read();
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(
                    new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }
    }
}
