package ru.sfu.stankevich.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import ru.sfu.stankevich.domain.Machine;
import ru.sfu.stankevich.domain.RepairRequest;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.enums.NotificationType;
import ru.sfu.stankevich.domain.enums.RequestStatus;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.error.ApiException;
import ru.sfu.stankevich.repository.AttachmentRepository;
import ru.sfu.stankevich.repository.AuditLogRepository;
import ru.sfu.stankevich.repository.CommentRepository;
import ru.sfu.stankevich.repository.MachineRepository;
import ru.sfu.stankevich.repository.RepairRequestRepository;
import ru.sfu.stankevich.repository.UserRepository;
import ru.sfu.stankevich.security.UserPrincipal;
import ru.sfu.stankevich.web.dto.AssignTechnicianPayload;
import ru.sfu.stankevich.web.dto.CreateRequestPayload;
import ru.sfu.stankevich.web.dto.PageResponse;
import ru.sfu.stankevich.web.dto.PeriodReportDto;
import ru.sfu.stankevich.web.dto.ReplaceRequestPayload;
import ru.sfu.stankevich.web.dto.RequestDetailDto;
import ru.sfu.stankevich.web.dto.RequestDto;
import ru.sfu.stankevich.web.dto.StatusStatsDto;
import ru.sfu.stankevich.web.dto.UpdateRequestPayload;
import ru.sfu.stankevich.web.dto.UpdateStatusPayload;

@ExtendWith(MockitoExtension.class)
class RequestServiceTest {

    @Mock private RepairRequestRepository requestRepository;
    @Mock private MachineRepository machineRepository;
    @Mock private UserRepository userRepository;
    @Mock private CommentRepository commentRepository;
    @Mock private AttachmentRepository attachmentRepository;
    @Mock private AuditLogRepository auditLogRepository;
    @Mock private AuditService auditService;
    @Mock private NotificationService notificationService;
    @Mock private WebhookService webhookService;

    private IdempotencyService idempotencyService;
    private RequestService requestService;

    @BeforeEach
    void setUp() {
        idempotencyService = new IdempotencyService();
        requestService =
                new RequestService(
                        requestRepository,
                        machineRepository,
                        userRepository,
                        commentRepository,
                        attachmentRepository,
                        auditLogRepository,
                        new AccessPolicy(),
                        new StatusTransitionPolicy(),
                        auditService,
                        notificationService,
                        idempotencyService,
                        webhookService);
    }

    @Test
    void listRejectsInvalidSortAndOrderAndReturnsEmptyPageMeta() {
        UserPrincipal manager = principal(UUID.randomUUID(), Role.MANAGER);

        assertThatThrownBy(
                        () ->
                                requestService.list(
                                        1,
                                        10,
                                        null,
                                        null,
                                        "password_hash",
                                        "desc",
                                        null,
                                        null,
                                        manager))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));

        assertThatThrownBy(
                        () ->
                                requestService.list(
                                        1,
                                        10,
                                        null,
                                        null,
                                        "created_at",
                                        "sideways",
                                        null,
                                        null,
                                        manager))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));

        when(requestRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(Page.empty());

        PageResponse<RequestDto> empty =
                requestService.list(1, 10, null, null, "created_at", "asc", null, null, manager);
        assertThat(empty.data()).isEmpty();
        assertThat(empty.meta().pages()).isZero();
        assertThat(empty.meta().total()).isZero();
    }

    @Test
    void listReturnsMappedPageData() {
        UserPrincipal manager = principal(UUID.randomUUID(), Role.MANAGER);
        RepairRequest req =
                buildRequest(UUID.randomUUID(), UUID.randomUUID(), null, RequestStatus.NEW);
        when(requestRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(req)));

        PageResponse<RequestDto> page =
                requestService.list(
                        1,
                        10,
                        RequestStatus.NEW,
                        "16K20",
                        "machine_name",
                        "desc",
                        null,
                        null,
                        manager);

        assertThat(page.data()).hasSize(1);
        assertThat(page.meta().total()).isEqualTo(1);
        assertThat(page.meta().pages()).isEqualTo(1);
    }

    @Test
    void getStatsScopesByRoleAndValidatesFilterType() {
        UUID clientId = UUID.randomUUID();
        UserPrincipal client = principal(clientId, Role.CLIENT);
        when(requestRepository.countGroupedByStatus(clientId, null))
                .thenReturn(List.<Object[]>of(new Object[] {RequestStatus.NEW, 3L}));

        StatusStatsDto stats = requestService.getStats(null, null, client);
        assertThat(stats.newCount()).isEqualTo(3L);
        assertThat(stats.inProgress()).isZero();

        UserPrincipal manager = principal(UUID.randomUUID(), Role.MANAGER);
        assertThatThrownBy(() -> requestService.getStats(UUID.randomUUID(), "unknown", manager))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void createReusesExistingMachineAndNotifiesActiveManagers() {
        UUID clientId = UUID.randomUUID();
        User client = user(clientId, "Клиент", Role.CLIENT);
        User manager = user(UUID.randomUUID(), "Менеджер", Role.MANAGER);
        Machine existingMachine = machine(client, "16K20", "SN-001");

        when(userRepository.findById(clientId)).thenReturn(Optional.of(client));
        when(machineRepository.findByOwnerIdAndSerialNumber(clientId, "SN-001"))
                .thenReturn(Optional.of(existingMachine));
        when(requestRepository.save(any(RepairRequest.class)))
                .thenAnswer(
                        inv -> {
                            RepairRequest r = inv.getArgument(0);
                            r.setId(UUID.randomUUID());
                            return r;
                        });
        when(userRepository.findAllByRoleAndActiveTrue(Role.MANAGER)).thenReturn(List.of(manager));

        RequestDto dto =
                requestService.create(
                        new CreateRequestPayload("16K20", "Токарный", "SN-001", "Стук", "Петров"),
                        principal(clientId, Role.CLIENT));

        assertThat(dto.status()).isEqualTo(RequestStatus.NEW);
        verify(machineRepository, never()).save(any());
        verify(notificationService)
                .create(eq(manager), eq(NotificationType.REQUEST_CREATED), any(), any(), any());
    }

    @Test
    void assignRejectsDoneRequestAndNonManager() {
        UUID reqId = UUID.randomUUID();
        UUID techId = UUID.randomUUID();
        UserPrincipal tech = principal(techId, Role.TECHNICIAN);
        UserPrincipal manager = principal(UUID.randomUUID(), Role.MANAGER);

        assertThatThrownBy(
                        () ->
                                requestService.assign(
                                        reqId, new AssignTechnicianPayload(techId), tech))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        RepairRequest doneRequest =
                buildRequest(reqId, UUID.randomUUID(), techId, RequestStatus.DONE);
        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(doneRequest));

        assertThatThrownBy(
                        () ->
                                requestService.assign(
                                        reqId, new AssignTechnicianPayload(techId), manager))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void patchAndUpdateStatusEnforceRoleAndTransitionRules() {
        UUID reqId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        UUID techId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, clientId, techId, RequestStatus.IN_PROGRESS);
        User techUser = request.getAssignedTo();

        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(request));
        when(userRepository.getReferenceById(techId)).thenReturn(techUser);
        when(requestRepository.save(any(RepairRequest.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        UserPrincipal clientPrincipal = principal(clientId, Role.CLIENT);
        UserPrincipal techPrincipal = principal(techId, Role.TECHNICIAN);

        assertThatThrownBy(
                        () ->
                                requestService.patch(
                                        reqId,
                                        new UpdateRequestPayload(null, null, "note"),
                                        clientPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        RequestDto updated =
                requestService.updateStatus(
                        reqId,
                        new UpdateStatusPayload(RequestStatus.PAUSED, "Ждём деталь"),
                        techPrincipal);
        assertThat(updated.status()).isEqualTo(RequestStatus.PAUSED);
        verify(notificationService)
                .create(
                        eq(request.getClient()),
                        eq(NotificationType.STATUS_CHANGED),
                        any(),
                        any(),
                        eq(request));

        when(attachmentRepository.findAllByRequestIdOrderByCreatedAtAsc(reqId))
                .thenReturn(List.of());
        when(commentRepository.findAllByRequestIdAndInternalFalseOrderByCreatedAtAsc(reqId))
                .thenReturn(List.of());
        when(auditLogRepository.findAllByRequestIdOrderByCreatedAtDesc(reqId))
                .thenReturn(List.of());

        RequestDetailDto detail = requestService.getById(reqId, clientPrincipal);
        assertThat(detail.id()).isEqualTo(reqId);
    }

    @Test
    void replaceAndDeleteEnforceRoleAndIdempotency() {
        UUID reqId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        UUID managerId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, clientId, null, RequestStatus.NEW);
        User managerUser = user(managerId, "Менеджер", Role.MANAGER);
        UserPrincipal clientPrincipal = principal(clientId, Role.CLIENT);
        UserPrincipal managerPrincipal = principal(managerId, Role.MANAGER);

        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(request));
        when(userRepository.getReferenceById(managerId)).thenReturn(managerUser);
        when(requestRepository.save(any(RepairRequest.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        assertThatThrownBy(
                        () ->
                                requestService.replace(
                                        reqId,
                                        new ReplaceRequestPayload("Петров", "Новое описание", null),
                                        clientPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        RequestDto replaced =
                requestService.replace(
                        reqId,
                        new ReplaceRequestPayload(
                                "  Сидоров П.  ", "  Замена подшипника  ", "  Срочно  "),
                        managerPrincipal);
        assertThat(replaced.contactPerson()).isEqualTo("Сидоров П.");
        assertThat(replaced.description()).isEqualTo("Замена подшипника");
        assertThat(replaced.internalNotes()).isEqualTo("Срочно");

        assertThatThrownBy(() -> requestService.delete(reqId, clientPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        when(requestRepository.findById(reqId)).thenReturn(Optional.of(request));
        requestService.delete(reqId, managerPrincipal);
        verify(requestRepository).delete(request);

        UUID missingId = UUID.randomUUID();
        when(requestRepository.findById(missingId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> requestService.delete(missingId, managerPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.NOT_FOUND));
    }

    private UserPrincipal principal(UUID id, Role role) {
        return new UserPrincipal(id, "user@test.com", "User", role, true);
    }

    @Test
    void createWithSameIdempotencyKeyReturnsExistingRequestWithoutDuplicate() {
        UUID clientId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        User client = user(clientId, "Клиент", Role.CLIENT);
        RepairRequest existing = buildRequest(reqId, clientId, null, RequestStatus.NEW);

        when(userRepository.findById(clientId)).thenReturn(Optional.of(client));
        when(machineRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(requestRepository.save(any()))
                .thenAnswer(
                        inv -> {
                            RepairRequest saved = inv.getArgument(0);
                            saved.setId(reqId);
                            return saved;
                        });
        when(userRepository.findAllByRoleAndActiveTrue(Role.MANAGER)).thenReturn(List.of());
        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(existing));

        UserPrincipal principal =
                new UserPrincipal(clientId, "c@test.ru", "Клиент", Role.CLIENT, true);
        CreateRequestPayload payload =
                new CreateRequestPayload(
                        "16K20", "Токарный станок", null, "Шум в шпинделе", "Иванов");

        RequestDto first = requestService.create(payload, "key-123", principal);
        RequestDto second = requestService.create(payload, "key-123", principal);

        assertThat(first.id()).isEqualTo(reqId);
        assertThat(second.id()).isEqualTo(reqId);
        verify(requestRepository).save(any());
        verify(webhookService).dispatchAfterCommit(eq("request_created"), any());
    }

    @Test
    void getReportAggregatesStatusesAndRejectsInvalidRange() {
        UUID managerId = UUID.randomUUID();
        UUID techId = UUID.randomUUID();
        UserPrincipal manager =
                new UserPrincipal(managerId, "m@test.ru", "Менеджер", Role.MANAGER, true);

        Instant from = Instant.parse("2026-12-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-16T00:00:00Z");

        assertThatThrownBy(() -> requestService.getReport(to, from, manager))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Invalid date range");

        RepairRequest r1 =
                buildRequest(
                        UUID.randomUUID(), UUID.randomUUID(), techId, RequestStatus.IN_PROGRESS);
        RepairRequest r2 =
                buildRequest(UUID.randomUUID(), UUID.randomUUID(), techId, RequestStatus.DONE);
        when(requestRepository.findAllByPeriod(from, to, null, null)).thenReturn(List.of(r1, r2));

        PeriodReportDto report = requestService.getReport(from, to, manager);

        assertThat(report.total()).isEqualTo(2);
        assertThat(report.byStatus().inProgress()).isEqualTo(1);
        assertThat(report.byStatus().done()).isEqualTo(1);
        assertThat(report.byTechnician()).hasSize(1);
        assertThat(report.byTechnician().get(0).active()).isEqualTo(1);
        assertThat(report.byTechnician().get(0).done()).isEqualTo(1);
    }

    private User user(UUID id, String name, Role role) {
        User u = new User();
        u.setId(id);
        u.setFullName(name);
        u.setRole(role);
        return u;
    }

    private Machine machine(User owner, String name, String serial) {
        Machine m = new Machine();
        m.setId(UUID.randomUUID());
        m.setOwner(owner);
        m.setMachineName(name);
        m.setMachineType("Станок");
        m.setSerialNumber(serial);
        return m;
    }

    private RepairRequest buildRequest(UUID id, UUID clientId, UUID techId, RequestStatus status) {
        User client = user(clientId, "Клиент", Role.CLIENT);
        RepairRequest r = new RepairRequest();
        r.setId(id);
        r.setClient(client);
        r.setMachine(machine(client, "16K20", "SN-1"));
        r.setContactPerson("Петров");
        r.setDescription("Поломка");
        r.setStatus(status);
        if (techId != null) {
            r.setAssignedTo(user(techId, "Техник", Role.TECHNICIAN));
        }
        return r;
    }
}
