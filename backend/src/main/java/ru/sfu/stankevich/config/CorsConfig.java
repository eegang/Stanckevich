package ru.sfu.stankevich.config;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration
public class CorsConfig {

    private static final List<String> ALLOWED_METHODS =
            List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");
    private static final List<String> ALLOWED_HEADERS =
            List.of(
                    "Content-Type",
                    "X-XSRF-TOKEN",
                    "Idempotency-Key",
                    "Accept",
                    "Origin",
                    "X-Requested-With");

    @Bean
    public CorsConfigurationSource corsConfigurationSource(
            AppProperties properties, Environment environment) {
        List<String> origins =
                properties.getCors().getAllowedOrigins() == null
                        ? List.of()
                        : properties.getCors().getAllowedOrigins().stream()
                                .filter(o -> o != null && !o.isBlank())
                                .map(CorsConfig::stripTrailingSlashes)
                                .toList();

        boolean isDevOrTest =
                environment != null
                        && environment.acceptsProfiles(Profiles.of("dev", "test"))
                        && !environment.acceptsProfiles(Profiles.of("prod"));
        if (!isDevOrTest) {
            validateProdOrigins(origins);
        }

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        if (origins.isEmpty()) {
            // Empty list allows same-origin requests while rejecting all cross-origin requests.
            return source;
        }

        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(origins);
        config.setAllowedMethods(ALLOWED_METHODS);
        config.setAllowedHeaders(ALLOWED_HEADERS);
        config.setAllowCredentials(true);
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    static void validateProdOrigins(List<String> origins) {
        for (String origin : origins) {
            String normalized = stripTrailingSlashes(origin);
            String lower = normalized.toLowerCase(Locale.ROOT);
            if ("*".equals(lower)) {
                throw new IllegalStateException(
                        "Wildcard CORS origin is not allowed outside dev/test profile");
            }
            URI uri;
            try {
                uri = URI.create(normalized);
            } catch (IllegalArgumentException ex) {
                throw new IllegalStateException("Invalid CORS origin: " + origin, ex);
            }
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(scheme) || host == null || host.isBlank()) {
                throw new IllegalStateException(
                        "Only https:// CORS origins are allowed outside dev/test profile: "
                                + origin);
            }
            String lowerHost = host.toLowerCase(Locale.ROOT);
            if ("localhost".equals(lowerHost)
                    || lowerHost.endsWith(".localhost")
                    || "127.0.0.1".equals(lowerHost)
                    || "0.0.0.0".equals(lowerHost)
                    || "::1".equals(lowerHost)
                    || "[::1]".equals(lowerHost)) {
                throw new IllegalStateException(
                        "Insecure CORS origin is not allowed outside dev/test profile: " + origin);
            }
        }
    }

    static String stripTrailingSlashes(String value) {
        String result = value.trim();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }
}
