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
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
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
 * Ограничитель частоты запросов:
 *
 * <ul>
 *   <li>Per-IP и per-email лимит на {@code POST /auth/login} и {@code POST /auth/register}.
 *   <li>Per-user лимит на {@code POST /requests} и {@code POST /requests/{id}/upload}.
 *   <li>Не доверяет подделываемому первому элементу {@code X-Forwarded-For} и никогда не очищает
 *       активные бакеты других IP при переполнении таблицы.
 * </ul>
 */
@Component
public class AuthRateLimitFilter extends OncePerRequestFilter {

    private static final Set<String> AUTH_PATHS = Set.of("/auth/login", "/auth/register");
    private static final int MAX_BUCKETS = 10_000;
    private static final int MAX_AUTH_BODY_BYTES = 64 * 1024;
    private static final Pattern SAFE_IP_PATTERN = Pattern.compile("^[0-9a-fA-F:.]{3,45}$");

    private final boolean enabled;
    private final boolean trustProxy;
    private final int maxRequests;
    private final int emailMaxRequests;
    private final int apiMaxRequests;
    private final long windowSeconds;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final ConcurrentHashMap<String, WindowCounter> buckets = new ConcurrentHashMap<>();
    private final AtomicLong lastCleanupEpochSecond;

    @Autowired
    public AuthRateLimitFilter(AppProperties properties, ObjectMapper objectMapper) {
        this(
                properties.getRateLimit().isEnabled(),
                properties.getRateLimit().isTrustProxy(),
                properties.getRateLimit().getMaxRequests(),
                properties.getRateLimit().getEmailMaxRequests(),
                properties.getRateLimit().getApiMaxRequests(),
                properties.getRateLimit().getWindowSeconds(),
                objectMapper,
                Clock.systemUTC());
    }

    AuthRateLimitFilter(
            boolean enabled,
            boolean trustProxy,
            int maxRequests,
            int emailMaxRequests,
            int apiMaxRequests,
            long windowSeconds,
            ObjectMapper objectMapper,
            Clock clock) {
        this.enabled = enabled;
        this.trustProxy = trustProxy;
        this.maxRequests = Math.max(1, maxRequests);
        this.emailMaxRequests = Math.max(1, emailMaxRequests);
        this.apiMaxRequests = Math.max(1, apiMaxRequests);
        this.windowSeconds = Math.max(1L, windowSeconds);
        this.objectMapper = objectMapper.copy();
        this.clock = clock;
        this.lastCleanupEpochSecond = new AtomicLong(clock.instant().getEpochSecond());
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (!enabled || !"POST".equalsIgnoreCase(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }

        String path = resolvePath(request);
        long now = clock.instant().getEpochSecond();

        if (AUTH_PATHS.contains(path)) {
            handleAuthRateLimit(request, response, filterChain, path, now);
            return;
        }

        String apiGroup = resolveApiRateLimitGroup(path);
        if (apiGroup != null) {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getPrincipal() instanceof UserPrincipal principal) {
                cleanupExpiredBucketsIfNeeded(now);
                String userKey = "user:" + apiGroup + ":" + principal.id();
                long retryAfter = checkBucket(userKey, apiMaxRequests, now);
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
        cleanupExpiredBucketsIfNeeded(now);

        String clientIp = resolveClientIp(request);
        String ipKey = "ip:" + path + ":" + clientIp;
        long ipRetry = checkBucket(ipKey, maxRequests, now);
        if (ipRetry > 0) {
            writeRateLimitExceeded(response, ipRetry);
            return;
        }

        byte[] bodyBytes = readLimitedBody(request);
        if (bodyBytes == null) {
            writePayloadTooLarge(response);
            return;
        }

        String email = extractNormalizedEmail(bodyBytes);
        if (email != null) {
            String emailKey = "email:" + path + ":" + email;
            long emailRetry = checkBucket(emailKey, emailMaxRequests, now);
            if (emailRetry > 0) {
                writeRateLimitExceeded(response, emailRetry);
                return;
            }
        }

        filterChain.doFilter(new CachedBodyHttpServletRequest(request, bodyBytes), response);
    }

    /**
     * Checks and increments a bucket without ever evicting active buckets belonging to other keys.
     *
     * @return 0 if allowed, or retry-after seconds (&gt; 0) if limit exceeded
     */
    private long checkBucket(String bucketKey, int limit, long now) {
        if (!buckets.containsKey(bucketKey) && buckets.size() >= MAX_BUCKETS) {
            buckets.entrySet()
                    .removeIf(entry -> now - entry.getValue().windowStart >= windowSeconds);
            if (buckets.size() >= MAX_BUCKETS) {
                return windowSeconds;
            }
        }

        WindowCounter counter =
                buckets.compute(
                        bucketKey,
                        (key, existing) -> {
                            if (existing == null || now - existing.windowStart >= windowSeconds) {
                                return new WindowCounter(now, 1);
                            }
                            return new WindowCounter(existing.windowStart, existing.count + 1);
                        });

        if (counter.count > limit) {
            return Math.max(1L, windowSeconds - (now - counter.windowStart));
        }
        return 0L;
    }

    int getBucketCount() {
        return buckets.size();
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

    private static String resolveApiRateLimitGroup(String path) {
        if ("/requests".equals(path)) {
            return "requests_create";
        }
        if (path.startsWith("/requests/") && path.endsWith("/upload")) {
            return "requests_upload";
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

    private void cleanupExpiredBucketsIfNeeded(long now) {
        long previous = lastCleanupEpochSecond.get();
        if ((now - previous >= windowSeconds || buckets.size() >= MAX_BUCKETS)
                && lastCleanupEpochSecond.compareAndSet(previous, now)) {
            buckets.entrySet()
                    .removeIf(entry -> now - entry.getValue().windowStart >= windowSeconds);
        }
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
