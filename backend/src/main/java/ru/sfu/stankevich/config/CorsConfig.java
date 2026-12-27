package ru.sfu.stankevich.config;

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
                                .map(String::trim)
                                .toList();

        boolean isProd = environment != null && environment.acceptsProfiles(Profiles.of("prod"));
        if (isProd) {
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
            String lower = origin.toLowerCase(Locale.ROOT);
            if ("*".equals(lower)
                    || lower.contains("localhost")
                    || lower.contains("127.0.0.1")
                    || lower.contains("[::1]")) {
                throw new IllegalStateException(
                        "Insecure CORS origin is not allowed in prod profile: " + origin);
            }
        }
    }
}
