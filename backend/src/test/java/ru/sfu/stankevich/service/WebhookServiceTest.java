package ru.sfu.stankevich.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.sfu.stankevich.config.AppProperties;
import ru.sfu.stankevich.domain.Machine;
import ru.sfu.stankevich.domain.RepairRequest;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.enums.RequestStatus;

class WebhookServiceTest {

    @Test
    void buildsPayloadWithRequestMetadataAndSkipsBlankUrl() {
        AppProperties props = new AppProperties();
        WebhookService service = new WebhookService(props, new ObjectMapper());

        User client = new User();
        client.setId(UUID.randomUUID());
        Machine machine = new Machine();
        machine.setMachineName("ЧПУ Haas");
        RepairRequest req = new RepairRequest();
        req.setId(UUID.randomUUID());
        req.setClient(client);
        req.setMachine(machine);
        req.setStatus(RequestStatus.NEW);

        // Should safely no-op when webhook URL is blank
        service.dispatchAfterCommit("request_created", req);

        Map<String, Object> payload = service.buildPayload("request_created", req);
        assertThat(payload)
                .containsEntry("event", "request_created")
                .containsEntry("request_id", req.getId())
                .containsEntry("machine_name", "ЧПУ Haas")
                .containsEntry("status", "new")
                .containsEntry("client_id", client.getId());
    }
}
