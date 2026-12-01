package ru.sfu.stankevich.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.sfu.stankevich.config.AppProperties;

class JwtServiceTest {

    private static final String SECRET = "stankevich-super-secret-jwt-key-for-unit-tests-256-bit";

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

    private JwtService createService(String secret, long expirationMinutes) {
        AppProperties properties = new AppProperties();
        properties.getJwt().setSecret(secret);
        properties.getJwt().setExpirationMinutes(expirationMinutes);
        return new JwtService(properties);
    }
}
