package ru.sfu.stankevich.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import ru.sfu.stankevich.domain.IdempotencyKey;
import ru.sfu.stankevich.error.ApiException;
import ru.sfu.stankevich.repository.IdempotencyKeyRepository;

@ExtendWith(MockitoExtension.class)
class IdempotencyServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-27T12:00:00Z");

    @Mock private IdempotencyKeyRepository repository;

    private IdempotencyService service;

    @BeforeEach
    void setUp() {
        service = new IdempotencyService(repository, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void ignoresBlankKeysAndRejectsOverlongKey() {
        UUID userId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();

        service.record(userId, "   ", "hash", reqId);
        verify(repository, never()).saveAndFlush(any());
        assertThat(service.find(userId, "   ", "hash")).isEmpty();

        String overlong = "k".repeat(IdempotencyService.MAX_KEY_LENGTH + 1);
        assertThatThrownBy(() -> service.normalizeAndValidateKey(overlong))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));
    }

    @Test
    void recordsAndReplaysMatchingPayloadWithinTtl() {
        UUID userId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        String hash = service.hashPayload("16K20", "Токарный", "SN-1", "Стук", "Иванов");

        service.record(userId, "  idem-1  ", hash, reqId);

        ArgumentCaptor<IdempotencyKey> captor = ArgumentCaptor.forClass(IdempotencyKey.class);
        verify(repository).saveAndFlush(captor.capture());
        IdempotencyKey saved = captor.getValue();
        assertThat(saved.getUserId()).isEqualTo(userId);
        assertThat(saved.getIdempotencyKey()).isEqualTo("idem-1");
        assertThat(saved.getPayloadHash()).isEqualTo(hash);
        assertThat(saved.getRequestId()).isEqualTo(reqId);
        assertThat(saved.getExpiresAt()).isEqualTo(NOW.plus(IdempotencyService.DEFAULT_TTL));

        when(repository.findByUserIdAndIdempotencyKey(userId, "idem-1"))
                .thenReturn(Optional.of(saved));
        assertThat(service.find(userId, "idem-1", hash)).contains(reqId);
    }

    @Test
    void throwsConflictWhenPayloadHashDiffers() {
        UUID userId = UUID.randomUUID();
        IdempotencyKey existing = new IdempotencyKey();
        existing.setUserId(userId);
        existing.setIdempotencyKey("idem-2");
        existing.setPayloadHash(service.hashPayload("A", "B"));
        existing.setRequestId(UUID.randomUUID());
        existing.setExpiresAt(NOW.plusSeconds(3600));

        when(repository.findByUserIdAndIdempotencyKey(userId, "idem-2"))
                .thenReturn(Optional.of(existing));

        String differentHash = service.hashPayload("A", "C");
        assertThatThrownBy(() -> service.find(userId, "idem-2", differentHash))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void deletesExpiredKeyAndReturnsEmpty() {
        UUID userId = UUID.randomUUID();
        IdempotencyKey expired = new IdempotencyKey();
        expired.setUserId(userId);
        expired.setIdempotencyKey("idem-old");
        expired.setPayloadHash("hash");
        expired.setRequestId(UUID.randomUUID());
        expired.setExpiresAt(NOW.minusSeconds(1));

        when(repository.findByUserIdAndIdempotencyKey(userId, "idem-old"))
                .thenReturn(Optional.of(expired));

        assertThat(service.find(userId, "idem-old", "hash")).isEmpty();
        verify(repository).delete(expired);
        verify(repository).flush();
    }

    @Test
    void hashPayloadDistinguishesFieldBoundariesAndPurgeDelegates() {
        String hash1 = service.hashPayload("a", "bc");
        String hash2 = service.hashPayload("ab", "c");
        assertThat(hash1).hasSize(64).isNotEqualTo(hash2);

        when(repository.deleteExpired(NOW)).thenReturn(3);
        assertThat(service.purgeExpired()).isEqualTo(3);

        service.purgeExpiredScheduled();
        verify(repository, org.mockito.Mockito.times(2)).deleteExpired(NOW);
    }
}
