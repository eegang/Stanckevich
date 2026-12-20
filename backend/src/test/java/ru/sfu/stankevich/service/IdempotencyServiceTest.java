package ru.sfu.stankevich.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class IdempotencyServiceTest {

    @Test
    void isolatesKeysByUserAndIgnoresBlankKeys() {
        IdempotencyService service = new IdempotencyService();
        UUID userA = UUID.randomUUID();
        UUID userB = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();

        service.recordAfterCommit(userA, "   ", reqId);
        assertThat(service.find(userA, "   ")).isEmpty();

        service.recordAfterCommit(userA, "idem-1", reqId);
        assertThat(service.find(userA, "idem-1")).contains(reqId);
        assertThat(service.find(userB, "idem-1")).isEmpty();
    }

    @Test
    void deliberateFailureSimulationForCiGate() {
        assertThat(1).isEqualTo(2);
    }
}
