package ru.sfu.stankevich.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.sfu.stankevich.domain.enums.RequestStatus;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.security.UserPrincipal;
import ru.sfu.stankevich.service.RequestService;
import ru.sfu.stankevich.web.dto.AssignTechnicianPayload;
import ru.sfu.stankevich.web.dto.CreateRequestPayload;
import ru.sfu.stankevich.web.dto.PageMetaDto;
import ru.sfu.stankevich.web.dto.PageResponse;
import ru.sfu.stankevich.web.dto.PeriodReportDto;
import ru.sfu.stankevich.web.dto.ReplaceRequestPayload;
import ru.sfu.stankevich.web.dto.RequestDetailDto;
import ru.sfu.stankevich.web.dto.RequestDto;
import ru.sfu.stankevich.web.dto.StatusStatsDto;
import ru.sfu.stankevich.web.dto.UpdateRequestPayload;
import ru.sfu.stankevich.web.dto.UpdateStatusPayload;

@ExtendWith(MockitoExtension.class)
class RequestControllerTest {

    @Mock private RequestService requestService;

    private RequestController controller;

    @BeforeEach
    void setUp() {
        controller = new RequestController(requestService);
    }

    @Test
    void delegatesAllEndpointsToRequestService() {
        UUID reqId = UUID.randomUUID();
        UUID techId = UUID.randomUUID();
        UserPrincipal manager =
                new UserPrincipal(UUID.randomUUID(), "m@test.com", "Manager", Role.MANAGER, true);
        UserPrincipal client =
                new UserPrincipal(UUID.randomUUID(), "c@test.com", "Client", Role.CLIENT, true);

        RequestDto sampleDto =
                new RequestDto(
                        reqId,
                        client.id(),
                        "Client",
                        "16K20",
                        "Токарный",
                        "SN-1",
                        "Стук",
                        "Иванов",
                        RequestStatus.NEW,
                        null,
                        null,
                        null,
                        0L,
                        Instant.now(),
                        Instant.now());

        PageResponse<RequestDto> page =
                new PageResponse<>(List.of(sampleDto), new PageMetaDto(1, 20, 1, 1));
        when(requestService.list(
                        1,
                        20,
                        RequestStatus.NEW,
                        "16K20",
                        "created_at",
                        "desc",
                        null,
                        null,
                        true,
                        manager))
                .thenReturn(page);
        assertThat(
                        controller.list(
                                1,
                                20,
                                RequestStatus.NEW,
                                "16K20",
                                "created_at",
                                "desc",
                                null,
                                null,
                                true,
                                manager))
                .isEqualTo(page);

        StatusStatsDto stats = new StatusStatsDto(1, 2, 0, 3);
        when(requestService.getStats(null, null, manager)).thenReturn(stats);
        assertThat(controller.stats(null, null, manager)).isEqualTo(stats);

        List<PeriodReportDto.TechnicianWorkloadDto> workload =
                List.of(new PeriodReportDto.TechnicianWorkloadDto(techId, "Tech", 3, 2, 1));
        when(requestService.getTechnicianWorkload(manager)).thenReturn(workload);
        assertThat(controller.workload(manager)).isEqualTo(workload);

        Instant from = Instant.parse("2026-12-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-27T00:00:00Z");
        PeriodReportDto report = new PeriodReportDto(from, to, 1, stats, workload, List.of());
        when(requestService.getReport(from, to, manager)).thenReturn(report);
        assertThat(controller.report(from, to, manager)).isEqualTo(report);

        RequestDetailDto detail =
                new RequestDetailDto(
                        reqId,
                        client.id(),
                        "Client",
                        "16K20",
                        "Токарный",
                        "SN-1",
                        "Стук",
                        "Иванов",
                        RequestStatus.NEW,
                        null,
                        null,
                        null,
                        0L,
                        Instant.now(),
                        Instant.now(),
                        List.of(),
                        List.of(),
                        List.of());
        when(requestService.getById(reqId, manager)).thenReturn(detail);
        assertThat(controller.getById(reqId, manager)).isEqualTo(detail);

        CreateRequestPayload createPayload =
                new CreateRequestPayload("16K20", "Токарный", "SN-1", "Стук", "Иванов");
        when(requestService.create(createPayload, "idem-1", client)).thenReturn(sampleDto);
        assertThat(controller.create(createPayload, "idem-1", client)).isEqualTo(sampleDto);

        ReplaceRequestPayload replacePayload =
                new ReplaceRequestPayload("Иванов", "Новое описание", "Заметка", 0L);
        when(requestService.replace(reqId, replacePayload, manager)).thenReturn(sampleDto);
        assertThat(controller.replace(reqId, replacePayload, manager)).isEqualTo(sampleDto);

        UpdateRequestPayload patchPayload =
                new UpdateRequestPayload(RequestStatus.IN_PROGRESS, techId, "note", null, 0L);
        when(requestService.patch(reqId, patchPayload, manager)).thenReturn(sampleDto);
        assertThat(controller.patch(reqId, patchPayload, manager)).isEqualTo(sampleDto);

        AssignTechnicianPayload assignPayload = new AssignTechnicianPayload(techId, 0L);
        when(requestService.assign(reqId, assignPayload, manager)).thenReturn(sampleDto);
        assertThat(controller.assign(reqId, assignPayload, manager)).isEqualTo(sampleDto);

        UpdateStatusPayload statusPayload =
                new UpdateStatusPayload(RequestStatus.PAUSED, "Причина", 0L);
        when(requestService.updateStatus(reqId, statusPayload, manager)).thenReturn(sampleDto);
        assertThat(controller.updateStatus(reqId, statusPayload, manager)).isEqualTo(sampleDto);

        controller.delete(reqId, manager);
        verify(requestService).delete(reqId, manager);
    }
}
