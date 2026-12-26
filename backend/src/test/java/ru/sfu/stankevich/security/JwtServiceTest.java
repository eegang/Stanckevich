package ru.sfu.stankevich.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import ru.sfu.stankevich.config.AppProperties;

class JwtServiceTest {

    private static final String SECRET = "stankevich-super-secret-jwt-key-for-unit-tests-256-bit";
    private static final String DEV_SECRET =
            "stankevich-dev-only-secret-key-at-least-32-bytes-long";

    @Test
    void generateAndExtractUserIdRoundtrip() {
        JwtService jwtService = createService(SECRET, 60);
        UUID userId = UUID.randomUUID();

        String token = jwtService.generateToken(userId);
        Optional<UUID> extracted = jwtService.extractUserId(token);

        assertThat(extracted).contains(userId);
    }

    @Test
    void rejectsMalformedOrTamperedToken() {
        JwtService jwtService = createService(SECRET, 60);
        JwtService otherService =
                createService("another-different-secret-key-for-testing-purposes-12345", 60);

        assertThat(jwtService.extractUserId("not.a.jwt")).isEmpty();
        assertThat(jwtService.extractUserId("")).isEmpty();
        assertThat(jwtService.extractUserId(null)).isEmpty();

        String foreignToken = otherService.generateToken(UUID.randomUUID());
        assertThat(jwtService.extractUserId(foreignToken)).isEmpty();
    }

    @Test
    void rejectsExpiredToken() {
        JwtService expiredService = createService(SECRET, -5);
        String token = expiredService.generateToken(UUID.randomUUID());

        assertThat(expiredService.extractUserId(token)).isEmpty();
    }

    @Test
    void failsFastWhenSecretIsMissingOrTooShort() {
        assertThatThrownBy(() -> createService(null, 60))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT secret must be configured");

        assertThatThrownBy(() -> createService("   ", 60))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT secret must be configured");

        assertThatThrownBy(() -> createService("short-secret-under-32-bytes", 60))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 32 bytes");
    }

    @Test
    void failsFastForPlaceholderOrDevSecretsOutsideDevProfile() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");

        assertThatThrownBy(() -> createService(DEV_SECRET, 60, prodEnv))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not allowed outside dev profile");

        assertThatThrownBy(
                        () ->
                                createService(
                                        "change_me_min_32_characters_jwt_signing_secret",
                                        60,
                                        prodEnv))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not allowed outside dev profile");

        assertThatThrownBy(
                        () ->
                                createService(
                                        "stankevich-dev-secret-key-at-least-32-bytes-long-change-in-prod",
                                        60,
                                        new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not allowed outside dev profile");
    }

    @Test
    void allowsDevSecretOnlyWhenDevProfileIsActiveWithoutProd() {
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");

        JwtService devService = createService(DEV_SECRET, 60, devEnv);
        UUID userId = UUID.randomUUID();
        assertThat(devService.extractUserId(devService.generateToken(userId))).contains(userId);

        MockEnvironment mixedEnv = new MockEnvironment();
        mixedEnv.setActiveProfiles("dev", "prod");
        assertThatThrownBy(() -> createService(DEV_SECRET, 60, mixedEnv))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not allowed outside dev profile");
    }

    private JwtService createService(String secret, long expirationMinutes) {
        return createService(secret, expirationMinutes, new MockEnvironment());
    }

    private JwtService createService(
            String secret, long expirationMinutes, MockEnvironment environment) {
        AppProperties properties = new AppProperties();
        properties.getJwt().setSecret(secret);
        properties.getJwt().setExpirationMinutes(expirationMinutes);
        return new JwtService(properties, environment);
    }
}
