package ru.sfu.stankevich.service;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Хранит ключи идемпотентности для предотвращения дублирования заявок при повторных POST-запросах.
 */
@Service
public class IdempotencyService {

    private static final int MAX_ENTRIES = 10_000;
    private final Map<String, UUID> cache = new ConcurrentHashMap<>();

    public Optional<UUID> find(UUID userId, String idempotencyKey) {
        String normalized = normalize(userId, idempotencyKey);
        if (normalized == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(cache.get(normalized));
    }

    public void recordAfterCommit(UUID userId, String idempotencyKey, UUID requestId) {
        String normalized = normalize(userId, idempotencyKey);
        if (normalized == null || requestId == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            store(normalized, requestId);
                        }
                    });
        } else {
            store(normalized, requestId);
        }
    }

    private void store(String compositeKey, UUID requestId) {
        if (cache.size() >= MAX_ENTRIES) {
            cache.clear();
        }
        cache.putIfAbsent(compositeKey, requestId);
    }

    private String normalize(UUID userId, String idempotencyKey) {
        if (userId == null || idempotencyKey == null) {
            return null;
        }
        String trimmed = idempotencyKey.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return userId + ":" + trimmed;
    }
}
