package ru.sfu.stankevich.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import ru.sfu.stankevich.config.AppProperties;
import ru.sfu.stankevich.error.ErrorResponse;

/**
 * Ограничитель частоты запросов (per-IP fixed-window rate limiter) для публичных эндпоинтов
 * аутентификации {@code POST /auth/login} и {@code POST /auth/register}.
 */
@Component
public class AuthRateLimitFilter extends OncePerRequestFilter {

    private static final Set<String> RATE_LIMITED_PATHS = Set.of("/auth/login", "/auth/register");
    private static final int MAX_BUCKETS = 10_000;

    private final boolean enabled;
    private final int maxRequests;
    private final long windowSeconds;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final ConcurrentHashMap<String, WindowCounter> buckets = new ConcurrentHashMap<>();
    private final AtomicLong lastCleanupEpochSecond;

    @Autowired
    public AuthRateLimitFilter(AppProperties properties, ObjectMapper objectMapper) {
        this(
                properties.getRateLimit().isEnabled(),
                properties.getRateLimit().getMaxRequests(),
                properties.getRateLimit().getWindowSeconds(),
                objectMapper,
                Clock.systemUTC());
    }

    AuthRateLimitFilter(
            boolean enabled,
            int maxRequests,
            long windowSeconds,
            ObjectMapper objectMapper,
            Clock clock) {
        this.enabled = enabled;
        this.maxRequests = Math.max(1, maxRequests);
        this.windowSeconds = Math.max(1L, windowSeconds);
        this.objectMapper = objectMapper.copy();
        this.clock = clock;
        this.lastCleanupEpochSecond = new AtomicLong(clock.instant().getEpochSecond());
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (!enabled || !isRateLimitedRequest(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        long now = clock.instant().getEpochSecond();
        cleanupExpiredBucketsIfNeeded(now);

        String path = resolvePath(request);
        String clientIp = resolveClientIp(request);
        String bucketKey = clientIp + ":" + path;

        if (!buckets.containsKey(bucketKey) && buckets.size() >= MAX_BUCKETS) {
            evictExcessBuckets(now);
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

        if (counter.count > maxRequests) {
            long retryAfter = Math.max(1L, windowSeconds - (now - counter.windowStart));
            writeRateLimitExceeded(response, retryAfter);
            return;
        }

        filterChain.doFilter(request, response);
    }

    int getBucketCount() {
        return buckets.size();
    }

    private boolean isRateLimitedRequest(HttpServletRequest request) {
        return "POST".equalsIgnoreCase(request.getMethod())
                && RATE_LIMITED_PATHS.contains(resolvePath(request));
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

    private String resolveClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            int comma = forwarded.indexOf(',');
            String first = (comma >= 0 ? forwarded.substring(0, comma) : forwarded).trim();
            if (!first.isEmpty()) {
                return first;
            }
        }
        String remoteAddr = request.getRemoteAddr();
        return remoteAddr != null && !remoteAddr.isBlank() ? remoteAddr : "unknown";
    }

    private void cleanupExpiredBucketsIfNeeded(long now) {
        long previous = lastCleanupEpochSecond.get();
        if ((now - previous >= windowSeconds || buckets.size() >= MAX_BUCKETS)
                && lastCleanupEpochSecond.compareAndSet(previous, now)) {
            buckets.entrySet()
                    .removeIf(entry -> now - entry.getValue().windowStart >= windowSeconds);
        }
    }

    private void evictExcessBuckets(long now) {
        buckets.entrySet().removeIf(entry -> now - entry.getValue().windowStart >= windowSeconds);
        if (buckets.size() < MAX_BUCKETS) {
            return;
        }
        int toRemove = buckets.size() - (MAX_BUCKETS / 2);
        Iterator<Map.Entry<String, WindowCounter>> iterator = buckets.entrySet().iterator();
        while (toRemove > 0 && iterator.hasNext()) {
            iterator.next();
            iterator.remove();
            toRemove--;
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

    private record WindowCounter(long windowStart, int count) {}
}
