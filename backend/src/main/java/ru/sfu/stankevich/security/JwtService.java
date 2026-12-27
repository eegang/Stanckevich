package ru.sfu.stankevich.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;
import ru.sfu.stankevich.config.AppProperties;

@Service
public final class JwtService {

    private static final int MIN_SECRET_BYTES = 32;
    private static final String TOKEN_VERSION_CLAIM = "ver";

    private static final Set<String> KNOWN_INSECURE_SECRETS =
            Set.of(
                    "stankevich-dev-secret-key-at-least-32-bytes-long-change-in-prod",
                    "stankevich-dev-only-secret-key-at-least-32-bytes-long",
                    "change_me_min_32_characters_jwt_signing_secret");

    private static final List<String> INSECURE_PLACEHOLDER_MARKERS =
            List.of(
                    "change_me",
                    "change-me",
                    "changeme",
                    "change-in-prod",
                    "dev-secret",
                    "dev-only");

    private final SecretKey signingKey;
    private final long expirationMinutes;

    public record TokenClaims(UUID userId, int tokenVersion) {}

    public JwtService(AppProperties properties) {
        this(properties, null);
    }

    @Autowired
    public JwtService(AppProperties properties, Environment environment) {
        String secret = properties.getJwt().getSecret();
        validateSecret(secret, environment);
        this.signingKey = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.expirationMinutes = properties.getJwt().getExpirationMinutes();
    }

    public String generateToken(UUID userId) {
        return generateToken(userId, 0);
    }

    public String generateToken(UUID userId, int tokenVersion) {
        Instant now = Instant.now();
        Instant expiresAt = now.plus(expirationMinutes, ChronoUnit.MINUTES);
        return Jwts.builder()
                .subject(userId.toString())
                .claim(TOKEN_VERSION_CLAIM, tokenVersion)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .signWith(signingKey)
                .compact();
    }

    public Optional<TokenClaims> extractClaims(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        try {
            Claims claims =
                    Jwts.parser()
                            .verifyWith(signingKey)
                            .build()
                            .parseSignedClaims(token)
                            .getPayload();
            String sub = claims.getSubject();
            if (sub == null || sub.isBlank()) {
                return Optional.empty();
            }
            Object verObj = claims.get(TOKEN_VERSION_CLAIM);
            if (!(verObj instanceof Number verNumber)) {
                return Optional.empty();
            }
            int tokenVersion = verNumber.intValue();
            if (tokenVersion < 0) {
                return Optional.empty();
            }
            return Optional.of(new TokenClaims(UUID.fromString(sub), tokenVersion));
        } catch (JwtException | IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    public Optional<UUID> extractUserId(String token) {
        return extractClaims(token).map(TokenClaims::userId);
    }

    private static void validateSecret(String secret, Environment environment) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException(
                    "JWT secret must be configured via JWT_SECRET (app.jwt.secret)");
        }
        String trimmed = secret.trim();
        if (trimmed.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "JWT secret must be at least " + MIN_SECRET_BYTES + " bytes long");
        }
        boolean isDevProfile =
                environment != null && environment.acceptsProfiles(Profiles.of("dev"));
        boolean isProdProfile =
                environment != null && environment.acceptsProfiles(Profiles.of("prod"));
        boolean allowDevSecret = isDevProfile && !isProdProfile;

        if (!allowDevSecret && isInsecurePlaceholderSecret(trimmed)) {
            throw new IllegalStateException(
                    "Default or placeholder JWT secret is not allowed outside dev profile");
        }
    }

    private static boolean isInsecurePlaceholderSecret(String secret) {
        if (KNOWN_INSECURE_SECRETS.contains(secret)) {
            return true;
        }
        String lower = secret.toLowerCase(Locale.ROOT);
        for (String marker : INSECURE_PLACEHOLDER_MARKERS) {
            if (lower.contains(marker)) {
                return true;
            }
        }
        return false;
    }
}
