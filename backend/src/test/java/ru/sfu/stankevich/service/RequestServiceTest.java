package ru.sfu.stankevich.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import ru.sfu.stankevich.domain.AuditLog;
import ru.sfu.stankevich.domain.IdempotencyKey;
import ru.sfu.stankevich.domain.Machine;
import ru.sfu.stankevich.domain.RepairRequest;
import ru.sfu.stankevich.domain.SystemAuditLog;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.enums.NotificationType;
import ru.sfu.stankevich.domain.enums.RequestStatus;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.error.ApiException;
import ru.sfu.stankevich.repository.AttachmentRepository;
import ru.sfu.stankevich.repository.AuditLogRepository;
import ru.sfu.stankevich.repository.CommentRepository;
import ru.sfu.stankevich.repository.IdempotencyKeyRepository;
import ru.sfu.stankevich.repository.MachineRepository;
import ru.sfu.stankevich.repository.RepairRequestRepository;
import ru.sfu.stankevich.repository.SystemAuditLogRepository;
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
    @Mock private SystemAuditLogRepository systemAuditLogRepository;
    @Mock private IdempotencyKeyRepository idempotencyKeyRepository;
    @Mock private AuditService auditService;
    @Mock private NotificationService notificationService;
    @Mock private WebhookService webhookService;
    @Mock private AttachmentService attachmentService;

    private IdempotencyService idempotencyService;
    private RequestService requestService;

    @BeforeEach
    void setUp() {
        idempotencyService = new IdempotencyService(idempotencyKeyRepository);
        requestService =
                new RequestService(
                        requestRepository,
                        machineRepository,
                        userRepository,
                        commentRepository,
                        attachmentRepository,
                        auditLogRepository,
                        systemAuditLogRepository,
                        new ObjectMapper(),
                        new AccessPolicy(),
                        new StatusTransitionPolicy(),
                        auditService,
                        notificationService,
                        idempotencyService,
                        webhookService,
                        attachmentService,
                        null);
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
    void listMasksInternalNotesForClientAndExposesVersion() {
        UUID clientId = UUID.randomUUID();
        UserPrincipal manager = principal(UUID.randomUUID(), Role.MANAGER);
        UserPrincipal client = principal(clientId, Role.CLIENT);
        RepairRequest req = buildRequest(UUID.randomUUID(), clientId, null, RequestStatus.NEW);
        req.setInternalNotes("Служебная заметка");
        req.setVersion(3L);
        when(requestRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(req)));

        PageResponse<RequestDto> managerPage =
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
        assertThat(managerPage.data()).hasSize(1);
        assertThat(managerPage.data().get(0).internalNotes()).isEqualTo("Служебная заметка");
        assertThat(managerPage.data().get(0).version()).isEqualTo(3L);

        PageResponse<RequestDto> clientPage =
                requestService.list(1, 10, null, null, "created_at", "desc", null, null, client);
        assertThat(clientPage.data()).hasSize(1);
        assertThat(clientPage.data().get(0).internalNotes()).isNull();
        assertThat(clientPage.data().get(0).version()).isEqualTo(3L);
    }

    @Test
    void getByIdReturns404ForForeignClientOrUnassignedTechnician() {
        UUID reqId = UUID.randomUUID();
        RepairRequest req =
                buildRequest(
                        reqId, UUID.randomUUID(), UUID.randomUUID(), RequestStatus.IN_PROGRESS);
        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(req));

        UserPrincipal foreignClient = principal(UUID.randomUUID(), Role.CLIENT);
        UserPrincipal foreignTech = principal(UUID.randomUUID(), Role.TECHNICIAN);

        assertThatThrownBy(() -> requestService.getById(reqId, foreignClient))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> requestService.getById(reqId, foreignTech))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void getStatsScopesByRoleIsFailClosedAndValidatesFilterType() {
        UUID clientId = UUID.randomUUID();
        UserPrincipal client = principal(clientId, Role.CLIENT);
        when(requestRepository.countGroupedByStatus(clientId, null))
                .thenReturn(List.<Object[]>of(new Object[] {RequestStatus.NEW, 3L}));

        StatusStatsDto stats = requestService.getStats(null, null, client);
        assertThat(stats.newCount()).isEqualTo(3L);
        assertThat(stats.inProgress()).isZero();

        // M-2.4: Fail-closed when user/role is null
        assertThatThrownBy(() -> requestService.getStats(null, null, null))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        UserPrincipal nullRole =
                new UserPrincipal(UUID.randomUUID(), "x@test.com", "X", null, true);
        assertThatThrownBy(() -> requestService.getStats(null, null, nullRole))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        UserPrincipal manager = principal(UUID.randomUUID(), Role.MANAGER);
        assertThatThrownBy(() -> requestService.getStats(UUID.randomUUID(), "unknown", manager))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void getTechnicianWorkloadAggregatesAllActiveTechniciansAndBlocksNonManagers() {
        UserPrincipal client = principal(UUID.randomUUID(), Role.CLIENT);
        assertThatThrownBy(() -> requestService.getTechnicianWorkload(client))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        UUID tech1Id = UUID.randomUUID();
        UUID tech2Id = UUID.randomUUID();
        User tech1 = user(tech1Id, "Иванов", Role.TECHNICIAN);
        User tech2 = user(tech2Id, "Петров", Role.TECHNICIAN);

        when(userRepository.findAllByRoleAndActiveTrueOrderByFullNameAsc(Role.TECHNICIAN))
                .thenReturn(List.of(tech1, tech2));
        when(requestRepository.countGroupedByTechnicianAndStatus())
                .thenReturn(
                        List.of(
                                new Object[] {tech1Id, RequestStatus.IN_PROGRESS, 2L},
                                new Object[] {tech1Id, RequestStatus.PAUSED, 1L},
                                new Object[] {tech1Id, RequestStatus.DONE, 4L}));

        List<PeriodReportDto.TechnicianWorkloadDto> workload =
                requestService.getTechnicianWorkload(principal(UUID.randomUUID(), Role.MANAGER));

        assertThat(workload).hasSize(2);
        assertThat(workload.get(0).technicianId()).isEqualTo(tech1Id);
        assertThat(workload.get(0).total()).isEqualTo(7L);
        assertThat(workload.get(0).active()).isEqualTo(3L);
        assertThat(workload.get(0).done()).isEqualTo(4L);
        assertThat(workload.get(1).technicianId()).isEqualTo(tech2Id);
        assertThat(workload.get(1).total()).isZero();
        assertThat(workload.get(1).active()).isZero();
    }

    @Test
    void createRejectsNonClientRolesPerFr02() {
        CreateRequestPayload payload =
                new CreateRequestPayload("16K20", "Токарный", "SN-001", "Стук", "Петров");

        assertThatThrownBy(
                        () ->
                                requestService.create(
                                        payload, principal(UUID.randomUUID(), Role.MANAGER)))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        assertThatThrownBy(
                        () ->
                                requestService.create(
                                        payload, principal(UUID.randomUUID(), Role.TECHNICIAN)))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void createReusesMatchingMachineAndRejectsMismatchedSerialMetadataWith409() {
        UUID clientId = UUID.randomUUID();
        User client = user(clientId, "Клиент", Role.CLIENT);
        User manager = user(UUID.randomUUID(), "Менеджер", Role.MANAGER);
        Machine existingMachine = machine(client, "16K20", "SN-001");
        existingMachine.setMachineType("Токарный");

        when(userRepository.findById(clientId)).thenReturn(Optional.of(client));
        when(machineRepository.findByOwnerIdAndSerialNumber(clientId, "SN-001"))
                .thenReturn(Optional.of(existingMachine));
        when(requestRepository.saveAndFlush(any(RepairRequest.class)))
                .thenAnswer(
                        inv -> {
                            RepairRequest r = inv.getArgument(0);
                            r.setId(UUID.randomUUID());
                            return r;
                        });
        when(userRepository.findAllByRoleAndActiveTrue(Role.MANAGER)).thenReturn(List.of(manager));

        // H-4: Matching name/type (case-insensitive) succeeds without overwriting machine
        RequestDto dto =
                requestService.create(
                        new CreateRequestPayload("16k20", "токарный", "SN-001", "Стук", "Петров"),
                        principal(clientId, Role.CLIENT));

        assertThat(dto.status()).isEqualTo(RequestStatus.NEW);
        verify(machineRepository, never()).save(any());
        verify(auditService)
                .log(
                        any(RepairRequest.class),
                        eq(client),
                        eq("request_created"),
                        isNull(),
                        eq("new"),
                        isNull(),
                        any(),
                        isNull());
        verify(notificationService)
                .create(
                        eq(manager),
                        eq(NotificationType.REQUEST_CREATED),
                        eq("Новая заявка"),
                        eq("Клиент создал заявку на «16K20»"),
                        any());

        // H-4: Conflicting machine_name or machine_type for existing serial -> 409 Conflict
        assertThatThrownBy(
                        () ->
                                requestService.create(
                                        new CreateRequestPayload(
                                                "Другой станок",
                                                "Токарный",
                                                "SN-001",
                                                "Стук",
                                                "Петров"),
                                        principal(clientId, Role.CLIENT)))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                            assertThat(apiEx.getDetail())
                                    .isEqualTo(
                                            "Machine with this serial number already exists with"
                                                    + " different name or type");
                        });
        assertThat(existingMachine.getMachineName()).isEqualTo("16K20");
    }

    @Test
    void createReusesNullSerialMachineWhenNameAndTypeMatch() {
        UUID clientId = UUID.randomUUID();
        User client = user(clientId, "Клиент", Role.CLIENT);
        Machine existingNullSerial = machine(client, "Пресс", null);
        existingNullSerial.setMachineType("Гидравлический");

        when(userRepository.findById(clientId)).thenReturn(Optional.of(client));
        when(machineRepository
                        .findFirstByOwnerIdAndSerialNumberIsNullAndMachineNameIgnoreCaseAndMachineTypeIgnoreCase(
                                clientId, "Пресс", "Гидравлический"))
                .thenReturn(Optional.of(existingNullSerial));
        when(requestRepository.saveAndFlush(any(RepairRequest.class)))
                .thenAnswer(
                        inv -> {
                            RepairRequest r = inv.getArgument(0);
                            r.setId(UUID.randomUUID());
                            return r;
                        });
        when(userRepository.findAllByRoleAndActiveTrue(Role.MANAGER)).thenReturn(List.of());

        RequestDto dto =
                requestService.create(
                        new CreateRequestPayload(
                                "Пресс", "Гидравлический", null, "Течь масла", "Петров"),
                        principal(clientId, Role.CLIENT));

        assertThat(dto.machineName()).isEqualTo("Пресс");
        verify(machineRepository, never()).save(any());
    }

    @Test
    void createHandlesConcurrentMachineUniqueRaceGracefully() {
        UUID clientId = UUID.randomUUID();
        User client = user(clientId, "Клиент", Role.CLIENT);
        Machine winnerMachine = machine(client, "16K20", "SN-RACE");
        winnerMachine.setMachineType("Токарный");

        when(userRepository.findById(clientId)).thenReturn(Optional.of(client));
        when(machineRepository.findByOwnerIdAndSerialNumber(clientId, "SN-RACE"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(winnerMachine));
        when(machineRepository.saveAndFlush(any(Machine.class)))
                .thenThrow(new DataIntegrityViolationException("uq_machines_owner_serial"));
        when(requestRepository.saveAndFlush(any(RepairRequest.class)))
                .thenAnswer(
                        inv -> {
                            RepairRequest r = inv.getArgument(0);
                            r.setId(UUID.randomUUID());
                            return r;
                        });
        when(userRepository.findAllByRoleAndActiveTrue(Role.MANAGER)).thenReturn(List.of());

        RequestDto dto =
                requestService.create(
                        new CreateRequestPayload("16K20", "Токарный", "SN-RACE", "Стук", "Петров"),
                        principal(clientId, Role.CLIENT));

        assertThat(dto.serialNumber()).isEqualTo("SN-RACE");
    }

    @Test
    void assignRejectsDoneRequestMissingOrStaleVersionPreservesPausedAndEmitsWebhooks() {
        UUID reqId = UUID.randomUUID();
        UUID techId = UUID.randomUUID();
        UUID managerId = UUID.randomUUID();
        UserPrincipal tech = principal(techId, Role.TECHNICIAN);
        UserPrincipal manager = principal(managerId, Role.MANAGER);

        assertThatThrownBy(
                        () ->
                                requestService.assign(
                                        reqId, new AssignTechnicianPayload(techId, 0L), tech))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        RepairRequest doneRequest =
                buildRequest(reqId, UUID.randomUUID(), techId, RequestStatus.DONE);
        doneRequest.setVersion(2L);
        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(doneRequest));

        // S10: missing version -> 422
        assertThatThrownBy(
                        () ->
                                requestService.assign(
                                        reqId, new AssignTechnicianPayload(techId), manager))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));

        // M1: stale version -> 409 Conflict
        assertThatThrownBy(
                        () ->
                                requestService.assign(
                                        reqId, new AssignTechnicianPayload(techId, 1L), manager))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.CONFLICT));

        // P4: DONE -> 400
        assertThatThrownBy(
                        () ->
                                requestService.assign(
                                        reqId, new AssignTechnicianPayload(techId, 2L), manager))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));

        // NEW -> IN_PROGRESS emits both technician_assigned and status_changed webhooks
        User newTech = user(techId, "Техник", Role.TECHNICIAN);
        User managerUser = user(managerId, "Менеджер", Role.MANAGER);
        RepairRequest newReq = buildRequest(reqId, UUID.randomUUID(), null, RequestStatus.NEW);
        newReq.setVersion(0L);
        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(newReq));
        when(userRepository.findByIdAndRoleAndActiveTrue(techId, Role.TECHNICIAN))
                .thenReturn(Optional.of(newTech));
        when(userRepository.getReferenceById(managerId)).thenReturn(managerUser);
        when(requestRepository.saveAndFlush(any(RepairRequest.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        RequestDto assigned =
                requestService.assign(reqId, new AssignTechnicianPayload(techId, 0L), manager);
        assertThat(assigned.status()).isEqualTo(RequestStatus.IN_PROGRESS);
        verify(webhookService).dispatchAfterCommit("technician_assigned", newReq);
        verify(webhookService).dispatchAfterCommit("status_changed", newReq);

        // Assigning technician to PAUSED request must NOT silently unpause to IN_PROGRESS
        UUID newTechId = UUID.randomUUID();
        User secondTech = user(newTechId, "Новый техник", Role.TECHNICIAN);
        RepairRequest pausedRequest =
                buildRequest(reqId, UUID.randomUUID(), techId, RequestStatus.PAUSED);
        pausedRequest.setVersion(1L);

        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(pausedRequest));
        when(userRepository.findByIdAndRoleAndActiveTrue(newTechId, Role.TECHNICIAN))
                .thenReturn(Optional.of(secondTech));

        RequestDto reassigned =
                requestService.assign(reqId, new AssignTechnicianPayload(newTechId, 1L), manager);
        assertThat(reassigned.status()).isEqualTo(RequestStatus.PAUSED);
        assertThat(reassigned.assignedTo()).isEqualTo(newTechId);
        verify(auditService)
                .log(
                        eq(pausedRequest),
                        eq(managerUser),
                        eq("assigned"),
                        eq("paused"),
                        eq("paused"),
                        any(),
                        any(),
                        isNull());
    }

    @Test
    void patchEnforcesAssignedGuardDoneGuardRequiredVersionAndHidesAuditLogsFromClient() {
        UUID reqId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        UUID techId = UUID.randomUUID();
        UUID managerId = UUID.randomUUID();
        User managerUser = user(managerId, "Менеджер", Role.MANAGER);
        User techUser = user(techId, "Техник", Role.TECHNICIAN);
        UserPrincipal clientPrincipal = principal(clientId, Role.CLIENT);
        UserPrincipal techPrincipal = principal(techId, Role.TECHNICIAN);
        UserPrincipal managerPrincipal = principal(managerId, Role.MANAGER);

        // M-2.3: Cannot transition unassigned NEW -> IN_PROGRESS without assigning a technician
        RepairRequest unassignedNew = buildRequest(reqId, clientId, null, RequestStatus.NEW);
        unassignedNew.setVersion(0L);
        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(unassignedNew));
        when(userRepository.getReferenceById(managerId)).thenReturn(managerUser);

        assertThatThrownBy(
                        () ->
                                requestService.patch(
                                        reqId,
                                        new UpdateRequestPayload(
                                                RequestStatus.IN_PROGRESS, null, null, null, 0L),
                                        managerPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                            assertThat(apiEx.getDetail())
                                    .isEqualTo(
                                            "Technician must be assigned before starting or"
                                                    + " completing request");
                        });

        // M5: PATCH assigning technician on NEW request transitions to IN_PROGRESS
        when(userRepository.findByIdAndRoleAndActiveTrue(techId, Role.TECHNICIAN))
                .thenReturn(Optional.of(techUser));
        when(requestRepository.saveAndFlush(any(RepairRequest.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        RequestDto patchAssigned =
                requestService.patch(
                        reqId,
                        new UpdateRequestPayload(null, techId, null, null, 0L),
                        managerPrincipal);
        assertThat(patchAssigned.status()).isEqualTo(RequestStatus.IN_PROGRESS);
        assertThat(patchAssigned.assignedTo()).isEqualTo(techId);
        verify(webhookService).dispatchAfterCommit("technician_assigned", unassignedNew);
        verify(webhookService).dispatchAfterCommit("status_changed", unassignedNew);

        // M1/S10: PATCH with null version -> 422; stale version -> 409 Conflict
        RepairRequest inProgressReq =
                buildRequest(reqId, clientId, techId, RequestStatus.IN_PROGRESS);
        inProgressReq.setVersion(5L);
        inProgressReq.setInternalNotes("Секретная заметка");
        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(inProgressReq));

        assertThatThrownBy(
                        () ->
                                requestService.patch(
                                        reqId,
                                        new UpdateRequestPayload(null, null, "note"),
                                        techPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));

        assertThatThrownBy(
                        () ->
                                requestService.patch(
                                        reqId,
                                        new UpdateRequestPayload(null, null, "note", null, 4L),
                                        techPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.CONFLICT));

        assertThatThrownBy(
                        () ->
                                requestService.patch(
                                        reqId,
                                        new UpdateRequestPayload(null, null, "note", null, 5L),
                                        clientPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        // PATCH to PAUSED with comment succeeds and emits Russian notification + webhook + audit
        when(userRepository.getReferenceById(techId)).thenReturn(inProgressReq.getAssignedTo());
        RequestDto patched =
                requestService.patch(
                        reqId,
                        new UpdateRequestPayload(
                                RequestStatus.PAUSED, null, null, "Ждём деталь", 5L),
                        techPrincipal);
        assertThat(patched.status()).isEqualTo(RequestStatus.PAUSED);
        verify(notificationService)
                .create(
                        eq(inProgressReq.getClient()),
                        eq(NotificationType.STATUS_CHANGED),
                        eq("Статус заявки изменён"),
                        eq("Заявка «16K20» переведена в статус «На паузе»"),
                        eq(inProgressReq));

        // S10: PATCH cannot modify DONE request (even internal_notes)
        RepairRequest doneReq = buildRequest(reqId, clientId, techId, RequestStatus.DONE);
        doneReq.setVersion(6L);
        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(doneReq));
        assertThatThrownBy(
                        () ->
                                requestService.patch(
                                        reqId,
                                        new UpdateRequestPayload(null, null, "late note", null, 6L),
                                        managerPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                            assertThat(apiEx.getDetail())
                                    .isEqualTo("Cannot modify a completed request");
                        });

        // getById masks internalNotes and omits auditLogs for CLIENT
        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(inProgressReq));
        when(attachmentRepository.findAllByRequestIdOrderByCreatedAtAsc(reqId))
                .thenReturn(List.of());
        when(commentRepository.findAllByRequestIdAndInternalFalseOrderByCreatedAtAsc(reqId))
                .thenReturn(List.of());

        RequestDetailDto clientDetail = requestService.getById(reqId, clientPrincipal);
        assertThat(clientDetail.id()).isEqualTo(reqId);
        assertThat(clientDetail.version()).isEqualTo(5L);
        assertThat(clientDetail.internalNotes()).isNull();
        assertThat(clientDetail.auditLogs()).isEmpty();
        verify(auditLogRepository, never()).findAllByRequestIdOrderByCreatedAtDesc(reqId);

        // Manager still sees internalNotes and auditLogs
        AuditLog logEntry = new AuditLog();
        logEntry.setId(UUID.randomUUID());
        logEntry.setRequest(inProgressReq);
        logEntry.setPerformedBy(managerUser);
        logEntry.setAction("request_updated");
        when(commentRepository.findAllByRequestIdOrderByCreatedAtAsc(reqId)).thenReturn(List.of());
        when(auditLogRepository.findAllByRequestIdOrderByCreatedAtDesc(reqId))
                .thenReturn(List.of(logEntry));
        RequestDetailDto managerDetail = requestService.getById(reqId, managerPrincipal);
        assertThat(managerDetail.internalNotes()).isEqualTo("Секретная заметка");
        assertThat(managerDetail.auditLogs()).hasSize(1);
    }

    @Test
    void updateStatusEnforcesAssignedTechnicianVersionAndRole() {
        UUID reqId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        UUID techId = UUID.randomUUID();
        UUID managerId = UUID.randomUUID();

        // M-2.3: Cannot transition unassigned NEW -> IN_PROGRESS via POST /status
        RepairRequest unassigned = buildRequest(reqId, clientId, null, RequestStatus.NEW);
        unassigned.setVersion(0L);
        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(unassigned));

        assertThatThrownBy(
                        () ->
                                requestService.updateStatus(
                                        reqId,
                                        new UpdateStatusPayload(
                                                RequestStatus.IN_PROGRESS, null, 0L),
                                        principal(managerId, Role.MANAGER)))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));

        RepairRequest request = buildRequest(reqId, clientId, techId, RequestStatus.IN_PROGRESS);
        request.setVersion(2L);
        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(request));

        assertThatThrownBy(
                        () ->
                                requestService.updateStatus(
                                        reqId,
                                        new UpdateStatusPayload(RequestStatus.DONE, null),
                                        principal(techId, Role.TECHNICIAN)))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));

        assertThatThrownBy(
                        () ->
                                requestService.updateStatus(
                                        reqId,
                                        new UpdateStatusPayload(RequestStatus.DONE, null, 1L),
                                        principal(techId, Role.TECHNICIAN)))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.CONFLICT));

        when(userRepository.getReferenceById(techId)).thenReturn(request.getAssignedTo());
        when(requestRepository.saveAndFlush(any(RepairRequest.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        RequestDto updated =
                requestService.updateStatus(
                        reqId,
                        new UpdateStatusPayload(RequestStatus.DONE, null, 2L),
                        principal(techId, Role.TECHNICIAN));
        assertThat(updated.status()).isEqualTo(RequestStatus.DONE);
    }

    @Test
    void replaceAndDeleteUseRowLockAndWriteImmutableSystemAuditSnapshot() {
        UUID reqId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        UUID techId = UUID.randomUUID();
        UUID managerId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, clientId, techId, RequestStatus.IN_PROGRESS);
        request.setVersion(1L);
        User managerUser = user(managerId, "Менеджер", Role.MANAGER);
        User techUser = request.getAssignedTo();
        UserPrincipal clientPrincipal = principal(clientId, Role.CLIENT);
        UserPrincipal techPrincipal = principal(techId, Role.TECHNICIAN);
        UserPrincipal managerPrincipal = principal(managerId, Role.MANAGER);

        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(request));
        when(userRepository.getReferenceById(managerId)).thenReturn(managerUser);
        when(userRepository.getReferenceById(techId)).thenReturn(techUser);
        when(requestRepository.saveAndFlush(any(RepairRequest.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        assertThatThrownBy(
                        () ->
                                requestService.replace(
                                        reqId,
                                        new ReplaceRequestPayload("Петров", "Поломка", null, 0L),
                                        managerPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.CONFLICT));

        assertThatThrownBy(
                        () ->
                                requestService.replace(
                                        reqId,
                                        new ReplaceRequestPayload("Петров", "Поломка", null, 1L),
                                        clientPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        // Technician CANNOT modify contactPerson or description
        assertThatThrownBy(
                        () ->
                                requestService.replace(
                                        reqId,
                                        new ReplaceRequestPayload(
                                                "Другой контакт", "Поломка", "Заметка", 1L),
                                        techPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        // Technician CAN update internalNotes when client fields are unchanged
        RequestDto techUpdated =
                requestService.replace(
                        reqId,
                        new ReplaceRequestPayload("Петров", "Поломка", "Заметка техника", 1L),
                        techPrincipal);
        assertThat(techUpdated.internalNotes()).isEqualTo("Заметка техника");

        // Manager can modify all fields
        RequestDto replaced =
                requestService.replace(
                        reqId,
                        new ReplaceRequestPayload(
                                "  Сидоров П.  ", "  Замена подшипника  ", "  Срочно  ", 1L),
                        managerPrincipal);
        assertThat(replaced.contactPerson()).isEqualTo("Сидоров П.");
        assertThat(replaced.description()).isEqualTo("Замена подшипника");
        assertThat(replaced.internalNotes()).isEqualTo("Срочно");

        // S10: PUT rejected on DONE request
        RepairRequest doneReq = buildRequest(reqId, clientId, techId, RequestStatus.DONE);
        doneReq.setVersion(2L);
        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(doneReq));
        assertThatThrownBy(
                        () ->
                                requestService.replace(
                                        reqId,
                                        new ReplaceRequestPayload("Петров", "Новое", null, 2L),
                                        managerPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));

        assertThatThrownBy(() -> requestService.delete(reqId, clientPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        // H-1: delete acquires FOR UPDATE lock, writes SystemAuditLog, deletes files, deletes row
        when(requestRepository.findByIdForUpdate(reqId)).thenReturn(Optional.of(request));
        requestService.delete(reqId, managerPrincipal);
        InOrder order = inOrder(requestRepository, systemAuditLogRepository, attachmentService);
        order.verify(requestRepository).findByIdForUpdate(reqId);
        ArgumentCaptor<SystemAuditLog> sysCaptor = ArgumentCaptor.forClass(SystemAuditLog.class);
        order.verify(systemAuditLogRepository).save(sysCaptor.capture());
        order.verify(attachmentService).deleteFilesForRequest(reqId);
        order.verify(requestRepository).delete(request);

        assertThat(sysCaptor.getValue().getEntityType()).isEqualTo("repair_request");
        assertThat(sysCaptor.getValue().getEntityId()).isEqualTo(reqId);
        assertThat(sysCaptor.getValue().getAction()).isEqualTo("request_deleted");
        assertThat(sysCaptor.getValue().getSnapshot()).contains("16K20");

        UUID missingId = UUID.randomUUID();
        when(requestRepository.findByIdForUpdate(missingId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> requestService.delete(missingId, managerPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void createWithSameIdempotencyKeyReturnsExistingRequestWithoutDuplicate() {
        UUID clientId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        User client = user(clientId, "Клиент", Role.CLIENT);
        RepairRequest existing = buildRequest(reqId, clientId, null, RequestStatus.NEW);

        CreateRequestPayload payload =
                new CreateRequestPayload(
                        "16K20", "Токарный станок", null, "Шум в шпинделе", "Иванов");
        String hash =
                idempotencyService.hashPayload(
                        "16K20", "Токарный станок", null, "Шум в шпинделе", "Иванов");

        IdempotencyKey storedKey = new IdempotencyKey();
        storedKey.setUserId(clientId);
        storedKey.setIdempotencyKey("key-123");
        storedKey.setPayloadHash(hash);
        storedKey.setRequestId(reqId);
        storedKey.setExpiresAt(Instant.now().plusSeconds(3600));

        when(idempotencyKeyRepository.findByUserIdAndIdempotencyKey(clientId, "key-123"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(storedKey));
        when(userRepository.findById(clientId)).thenReturn(Optional.of(client));
        when(machineRepository
                        .findFirstByOwnerIdAndSerialNumberIsNullAndMachineNameIgnoreCaseAndMachineTypeIgnoreCase(
                                clientId, "16K20", "Токарный станок"))
                .thenReturn(Optional.empty());
        when(machineRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(requestRepository.saveAndFlush(any()))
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

        RequestDto first = requestService.create(payload, "key-123", principal);
        RequestDto second = requestService.create(payload, "key-123", principal);

        assertThat(first.id()).isEqualTo(reqId);
        assertThat(second.id()).isEqualTo(reqId);
        verify(requestRepository).saveAndFlush(any());
        verify(idempotencyKeyRepository).saveAndFlush(any(IdempotencyKey.class));
        verify(webhookService).dispatchAfterCommit(eq("request_created"), any());
    }

    @Test
    void getReportUsesFullPeriodSqlAggregatesAndSetsTruncatedFlag() {
        UUID managerId = UUID.randomUUID();
        UUID techId = UUID.randomUUID();
        UserPrincipal manager =
                new UserPrincipal(managerId, "m@test.ru", "Менеджер", Role.MANAGER, true);
        UserPrincipal client =
                new UserPrincipal(UUID.randomUUID(), "c@test.ru", "Клиент", Role.CLIENT, true);
        UserPrincipal tech =
                new UserPrincipal(techId, "t@test.ru", "Техник", Role.TECHNICIAN, true);

        Instant from = Instant.parse("2026-12-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-16T00:00:00Z");

        // S5: Non-managers get 403
        assertThatThrownBy(() -> requestService.getReport(from, to, client))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        assertThatThrownBy(() -> requestService.getReport(from, to, tech))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        assertThatThrownBy(() -> requestService.getReport(to, from, manager))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Invalid date range");

        // S5: Range > 366 days rejected with 400
        Instant tooOld = Instant.parse("2024-01-01T00:00:00Z");
        assertThatThrownBy(() -> requestService.getReport(tooOld, to, manager))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));

        // H-3: Full-period SQL total is 1500 while returned items list is truncated to 2
        RepairRequest r1 =
                buildRequest(
                        UUID.randomUUID(), UUID.randomUUID(), techId, RequestStatus.IN_PROGRESS);
        RepairRequest r2 =
                buildRequest(UUID.randomUUID(), UUID.randomUUID(), techId, RequestStatus.DONE);
        when(requestRepository.countByPeriod(from, to)).thenReturn(1500L);
        when(requestRepository.countByPeriodGroupedByStatus(from, to))
                .thenReturn(
                        List.of(
                                new Object[] {RequestStatus.IN_PROGRESS, 900L},
                                new Object[] {RequestStatus.DONE, 600L}));
        when(requestRepository.countByPeriodGroupedByTechnicianAndStatus(from, to))
                .thenReturn(
                        List.of(
                                new Object[] {techId, "Техник", RequestStatus.IN_PROGRESS, 900L},
                                new Object[] {techId, "Техник", RequestStatus.DONE, 600L}));
        when(requestRepository.findAllByPeriod(from, to, null, null, PageRequest.of(0, 1000)))
                .thenReturn(List.of(r1, r2));

        PeriodReportDto report = requestService.getReport(from, to, manager);

        assertThat(report.total()).isEqualTo(1500L);
        assertThat(report.truncated()).isTrue();
        assertThat(report.returnedCount()).isEqualTo(2);
        assertThat(report.byStatus().inProgress()).isEqualTo(900L);
        assertThat(report.byStatus().done()).isEqualTo(600L);
        assertThat(report.byTechnician()).hasSize(1);
        assertThat(report.byTechnician().get(0).active()).isEqualTo(900L);
        assertThat(report.byTechnician().get(0).done()).isEqualTo(600L);
    }

    private UserPrincipal principal(UUID id, Role role) {
        return new UserPrincipal(id, "user@test.com", "User", role, true);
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
        r.setVersion(0L);
        if (techId != null) {
            r.setAssignedTo(user(techId, "Техник", Role.TECHNICIAN));
        }
        return r;
    }
}
