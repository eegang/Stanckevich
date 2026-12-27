package ru.sfu.stankevich.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.sfu.stankevich.domain.IdempotencyKey;
import ru.sfu.stankevich.error.ApiException;
import ru.sfu.stankevich.repository.IdempotencyKeyRepository;

/**
 * Персистентное хранилище ключей идемпотентности (БД PostgreSQL) с проверкой SHA-256 хэша тела
 * запроса, ограничением времени жизни (TTL, NFR-07) и периодической очисткой просроченных записей.
 */
@Service
public class IdempotencyService {

    public static final int MAX_KEY_LENGTH = 128;
    public static final Duration DEFAULT_TTL = Duration.ofHours(24);

    private static final Logger LOG = LoggerFactory.getLogger(IdempotencyService.class);

    private final IdempotencyKeyRepository repository;
    private final Clock clock;

    @Autowired
    public IdempotencyService(IdempotencyKeyRepository repository) {
        this(repository, Clock.systemUTC());
    }

    IdempotencyService(IdempotencyKeyRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    public String normalizeAndValidateKey(String idempotencyKey) {
        if (idempotencyKey == null) {
            return null;
        }
        String trimmed = idempotencyKey.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_KEY_LENGTH) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Idempotency-Key must be at most " + MAX_KEY_LENGTH + " characters");
        }
        return trimmed;
    }

    public String hashPayload(String... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            if (parts != null) {
                for (int i = 0; i < parts.length; i++) {
                    if (i > 0) {
                        digest.update((byte) '|');
                    }
                    String part = parts[i];
                    String encoded = part == null ? "<null>" : part.length() + ":" + part;
                    digest.update(encoded.getBytes(StandardCharsets.UTF_8));
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    @Transactional
    public Optional<UUID> find(UUID userId, String idempotencyKey, String payloadHash) {
        String key = normalizeAndValidateKey(idempotencyKey);
        if (userId == null || key == null) {
            return Optional.empty();
        }
        Optional<IdempotencyKey> existingOpt =
                repository.findByUserIdAndIdempotencyKey(userId, key);
        if (existingOpt.isEmpty()) {
            return Optional.empty();
        }
        IdempotencyKey entry = existingOpt.get();
        Instant now = Instant.now(clock);
        if (!entry.getExpiresAt().isAfter(now)) {
            repository.delete(entry);
            repository.flush();
            return Optional.empty();
        }
        if (payloadHash != null && !payloadHash.equals(entry.getPayloadHash())) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "Idempotency-Key already used with a different request payload");
        }
        return Optional.of(entry.getRequestId());
    }

    @Transactional
    public void record(UUID userId, String idempotencyKey, String payloadHash, UUID requestId) {
        String key = normalizeAndValidateKey(idempotencyKey);
        if (userId == null || key == null || requestId == null) {
            return;
        }
        Instant now = Instant.now(clock);
        IdempotencyKey entity = new IdempotencyKey();
        entity.setUserId(userId);
        entity.setIdempotencyKey(key);
        entity.setPayloadHash(payloadHash != null ? payloadHash : "");
        entity.setRequestId(requestId);
        entity.setCreatedAt(now);
        entity.setExpiresAt(now.plus(DEFAULT_TTL));
        repository.saveAndFlush(entity);
    }

    @Transactional
    public int purgeExpired() {
        return repository.deleteExpired(Instant.now(clock));
    }

    @Scheduled(fixedDelayString = "${app.idempotency.purge-interval-ms:3600000}")
    @Transactional
    public void purgeExpiredScheduled() {
        int removed = purgeExpired();
        if (removed > 0) {
            LOG.info("Purged {} expired idempotency keys", removed);
        }
    }
}
