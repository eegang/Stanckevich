package ru.sfu.stankevich.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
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
import ru.sfu.stankevich.repository.RepairRequestSpecifications;
import ru.sfu.stankevich.repository.UserRepository;
import ru.sfu.stankevich.security.UserPrincipal;
import ru.sfu.stankevich.web.dto.AssignTechnicianPayload;
import ru.sfu.stankevich.web.dto.AttachmentDto;
import ru.sfu.stankevich.web.dto.AuditLogDto;
import ru.sfu.stankevich.web.dto.CommentDto;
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

@Service
public class RequestService {

    private static final Map<String, String> SORT_WHITELIST =
            Map.of(
                    "created_at", "createdAt",
                    "updated_at", "updatedAt",
                    "status", "status",
                    "machine_name", "machine.machineName");

    private final RepairRequestRepository requestRepository;
    private final MachineRepository machineRepository;
    private final UserRepository userRepository;
    private final CommentRepository commentRepository;
    private final AttachmentRepository attachmentRepository;
    private final AuditLogRepository auditLogRepository;
    private final AccessPolicy accessPolicy;
    private final StatusTransitionPolicy statusTransitionPolicy;
    private final AuditService auditService;
    private final NotificationService notificationService;
    private final IdempotencyService idempotencyService;
    private final WebhookService webhookService;

    public RequestService(
            RepairRequestRepository requestRepository,
            MachineRepository machineRepository,
            UserRepository userRepository,
            CommentRepository commentRepository,
            AttachmentRepository attachmentRepository,
            AuditLogRepository auditLogRepository,
            AccessPolicy accessPolicy,
            StatusTransitionPolicy statusTransitionPolicy,
            AuditService auditService,
            NotificationService notificationService,
            IdempotencyService idempotencyService,
            WebhookService webhookService) {
        this.requestRepository = requestRepository;
        this.machineRepository = machineRepository;
        this.userRepository = userRepository;
        this.commentRepository = commentRepository;
        this.attachmentRepository = attachmentRepository;
        this.auditLogRepository = auditLogRepository;
        this.accessPolicy = accessPolicy;
        this.statusTransitionPolicy = statusTransitionPolicy;
        this.auditService = auditService;
        this.notificationService = notificationService;
        this.idempotencyService = idempotencyService;
        this.webhookService = webhookService;
    }

    @Transactional(readOnly = true)
    public PageResponse<RequestDto> list(
            int page,
            int limit,
            RequestStatus status,
            String search,
            String sortField,
            String order,
            UUID clientId,
            UUID assignedTo,
            UserPrincipal currentUser) {
        String mappedSort = SORT_WHITELIST.get(sortField);
        if (mappedSort == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid sort field");
        }
        Sort.Direction direction;
        if ("asc".equalsIgnoreCase(order)) {
            direction = Sort.Direction.ASC;
        } else if ("desc".equalsIgnoreCase(order)) {
            direction = Sort.Direction.DESC;
        } else {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid sort order");
        }

        Pageable pageable = PageRequest.of(page - 1, limit, Sort.by(direction, mappedSort));
        Specification<RepairRequest> spec =
                RepairRequestSpecifications.withFilters(
                        currentUser, status, search, clientId, assignedTo);
        Page<RepairRequest> result = requestRepository.findAll(spec, pageable);
        List<RequestDto> items = result.getContent().stream().map(RequestDto::from).toList();
        long total = result.getTotalElements();
        int pages = total == 0 ? 0 : (int) Math.ceil((double) total / limit);

        return new PageResponse<>(items, new PageMetaDto(page, limit, total, pages));
    }

    @Transactional(readOnly = true)
    public StatusStatsDto getStats(UUID filterId, String filterType, UserPrincipal currentUser) {
        UUID clientId = null;
        UUID assignedTo = null;

        if (currentUser.role() == Role.CLIENT) {
            clientId = currentUser.id();
        } else if (currentUser.role() == Role.TECHNICIAN) {
            assignedTo = currentUser.id();
        } else if (filterId != null && filterType != null) {
            if ("client".equals(filterType)) {
                clientId = filterId;
            } else if ("technician".equals(filterType)) {
                assignedTo = filterId;
            } else {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid filter_type");
            }
        }

        Map<RequestStatus, Long> counts = new EnumMap<>(RequestStatus.class);
        for (Object[] row : requestRepository.countGroupedByStatus(clientId, assignedTo)) {
            counts.put((RequestStatus) row[0], ((Number) row[1]).longValue());
        }
        return StatusStatsDto.fromMap(counts);
    }

    /**
     * Возвращает детальную карточку заявки с вложениями, комментариями и журналом аудита.
     *
     * @param id идентификатор заявки
     * @param currentUser текущий пользователь (для клиента скрываются внутренние комментарии)
     * @return детальное представление заявки
     */
    @Transactional(readOnly = true)
    public RequestDetailDto getById(UUID id, UserPrincipal currentUser) {
        RepairRequest request = loadAuthorizedRequest(id, currentUser);

        List<AttachmentDto> attachments =
                attachmentRepository.findAllByRequestIdOrderByCreatedAtAsc(id).stream()
                        .map(AttachmentDto::from)
                        .toList();

        List<CommentDto> comments =
                (currentUser.role() == Role.CLIENT
                                ? commentRepository
                                        .findAllByRequestIdAndInternalFalseOrderByCreatedAtAsc(id)
                                : commentRepository.findAllByRequestIdOrderByCreatedAtAsc(id))
                        .stream().map(CommentDto::from).toList();

        List<AuditLogDto> auditLogs =
                auditLogRepository.findAllByRequestIdOrderByCreatedAtDesc(id).stream()
                        .map(AuditLogDto::from)
                        .toList();

        return RequestDetailDto.from(request, attachments, comments, auditLogs);
    }

    @Transactional(readOnly = true)
    public PeriodReportDto getReport(Instant from, Instant to, UserPrincipal currentUser) {
        Instant effectiveTo = to != null ? to : Instant.now();
        Instant effectiveFrom = from != null ? from : effectiveTo.minus(30, ChronoUnit.DAYS);
        if (effectiveFrom.isAfter(effectiveTo)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid date range");
        }

        UUID clientId = currentUser.role() == Role.CLIENT ? currentUser.id() : null;
        UUID assignedTo = currentUser.role() == Role.TECHNICIAN ? currentUser.id() : null;
        List<RepairRequest> items =
                requestRepository.findAllByPeriod(effectiveFrom, effectiveTo, clientId, assignedTo);

        Map<RequestStatus, Long> statusCounts = new EnumMap<>(RequestStatus.class);
        Map<UUID, long[]> techStats = new LinkedHashMap<>();
        Map<UUID, String> techNames = new LinkedHashMap<>();

        for (RepairRequest item : items) {
            statusCounts.merge(item.getStatus(), 1L, Long::sum);
            if (item.getAssignedTo() != null) {
                UUID techId = item.getAssignedTo().getId();
                techNames.putIfAbsent(techId, item.getAssignedTo().getFullName());
                long[] counters = techStats.computeIfAbsent(techId, ignored -> new long[3]);
                counters[0]++;
                if (item.getStatus() == RequestStatus.DONE) {
                    counters[2]++;
                } else {
                    counters[1]++;
                }
            }
        }

        List<PeriodReportDto.TechnicianWorkloadDto> byTechnician = new ArrayList<>();
        for (Map.Entry<UUID, long[]> entry : techStats.entrySet()) {
            long[] c = entry.getValue();
            byTechnician.add(
                    new PeriodReportDto.TechnicianWorkloadDto(
                            entry.getKey(), techNames.get(entry.getKey()), c[0], c[1], c[2]));
        }

        return new PeriodReportDto(
                effectiveFrom,
                effectiveTo,
                items.size(),
                StatusStatsDto.fromMap(statusCounts),
                byTechnician,
                items.stream().map(RequestDto::from).toList());
    }

    @Transactional(rollbackFor = Exception.class)
    public RequestDto create(CreateRequestPayload payload, UserPrincipal currentUser) {
        return create(payload, null, currentUser);
    }

    @Transactional(rollbackFor = Exception.class)
    public RequestDto create(
            CreateRequestPayload payload, String idempotencyKey, UserPrincipal currentUser) {
        Optional<UUID> existingId = idempotencyService.find(currentUser.id(), idempotencyKey);
        if (existingId.isPresent()) {
            Optional<RepairRequest> existing =
                    requestRepository.findWithRelationsById(existingId.get());
            if (existing.isPresent()) {
                return RequestDto.from(existing.get());
            }
        }

        User client =
                userRepository
                        .findById(currentUser.id())
                        .orElseThrow(
                                () ->
                                        new ApiException(
                                                HttpStatus.UNAUTHORIZED,
                                                "User not found or inactive"));

        String serial = trimToNull(payload.serialNumber());
        Machine machine;
        if (serial != null) {
            machine =
                    machineRepository
                            .findByOwnerIdAndSerialNumber(client.getId(), serial)
                            .orElseGet(() -> createMachine(client, payload, serial));
        } else {
            machine = createMachine(client, payload, null);
        }

        RepairRequest request = new RepairRequest();
        request.setClient(client);
        request.setMachine(machine);
        request.setContactPerson(payload.contactPerson().trim());
        request.setDescription(payload.description().trim());
        request.setStatus(RequestStatus.NEW);

        RepairRequest saved = requestRepository.save(request);

        String message =
                client.getFullName() + " created request '" + machine.getMachineName() + "'";
        for (User manager : userRepository.findAllByRoleAndActiveTrue(Role.MANAGER)) {
            notificationService.create(
                    manager, NotificationType.REQUEST_CREATED, "New request", message, saved);
        }

        idempotencyService.recordAfterCommit(currentUser.id(), idempotencyKey, saved.getId());
        webhookService.dispatchAfterCommit("request_created", saved);

        return RequestDto.from(saved);
    }

    /**
     * Частично обновляет заявку (статус через машину состояний, назначение техника, заметки).
     *
     * @param id идентификатор заявки
     * @param payload изменяемые поля
     * @param currentUser текущий пользователь (клиентам изменение запрещено)
     * @return обновлённая заявка
     */
    @Transactional(rollbackFor = Exception.class)
    public RequestDto patch(UUID id, UpdateRequestPayload payload, UserPrincipal currentUser) {
        RepairRequest request = loadAuthorizedRequest(id, currentUser);

        if (currentUser.role() == Role.CLIENT) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Clients cannot update requests");
        }

        User actor = userRepository.getReferenceById(currentUser.id());
        Map<String, Object> oldValues = new LinkedHashMap<>();
        Map<String, Object> newValues = new LinkedHashMap<>();

        if (payload.status() != null && payload.status() != request.getStatus()) {
            // P3: Enforce state machine even on PATCH
            statusTransitionPolicy.validate(request.getStatus(), payload.status(), null);
            oldValues.put("status", request.getStatus().getValue());
            newValues.put("status", payload.status().getValue());
            request.setStatus(payload.status());
        }

        if (payload.assignedTo() != null) {
            if (currentUser.role() != Role.MANAGER) {
                throw new ApiException(
                        HttpStatus.FORBIDDEN, "Only managers can assign technicians");
            }
            User technician =
                    userRepository
                            .findByIdAndRoleAndActiveTrue(payload.assignedTo(), Role.TECHNICIAN)
                            .orElseThrow(
                                    () ->
                                            new ApiException(
                                                    HttpStatus.NOT_FOUND, "Technician not found"));
            UUID previousId =
                    request.getAssignedTo() != null ? request.getAssignedTo().getId() : null;
            oldValues.put("assigned_to", previousId != null ? previousId.toString() : null);
            newValues.put("assigned_to", technician.getId().toString());
            request.setAssignedTo(technician);
        }

        if (payload.internalNotes() != null) {
            oldValues.put("internal_notes", request.getInternalNotes());
            newValues.put("internal_notes", payload.internalNotes());
            request.setInternalNotes(payload.internalNotes());
        }

        RepairRequest saved = requestRepository.save(request);
        if (!newValues.isEmpty()) {
            auditService.log(
                    saved, actor, "request_updated", null, null, oldValues, newValues, null);
        }
        return RequestDto.from(saved);
    }

    @Transactional(rollbackFor = Exception.class)
    public RequestDto assign(UUID id, AssignTechnicianPayload payload, UserPrincipal currentUser) {
        if (currentUser.role() != Role.MANAGER) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only managers can assign technicians");
        }

        RepairRequest request =
                requestRepository
                        .findWithRelationsById(id)
                        .orElseThrow(
                                () -> new ApiException(HttpStatus.NOT_FOUND, "Request not found"));

        // P4: Cannot assign technician to a completed request
        if (request.getStatus() == RequestStatus.DONE) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST, "Cannot assign technician to a completed request");
        }

        User technician =
                userRepository
                        .findByIdAndRoleAndActiveTrue(payload.technicianId(), Role.TECHNICIAN)
                        .orElseThrow(
                                () ->
                                        new ApiException(
                                                HttpStatus.NOT_FOUND, "Technician not found"));

        String previousAssignee =
                request.getAssignedTo() != null ? request.getAssignedTo().getId().toString() : null;
        request.setAssignedTo(technician);
        request.setStatus(RequestStatus.IN_PROGRESS);

        RepairRequest saved = requestRepository.save(request);
        User actor = userRepository.getReferenceById(currentUser.id());

        Map<String, Object> oldValue = new LinkedHashMap<>();
        oldValue.put("assigned_to", previousAssignee);
        Map<String, Object> newValue = new LinkedHashMap<>();
        newValue.put("assigned_to", technician.getId().toString());
        newValue.put("status", RequestStatus.IN_PROGRESS.getValue());

        auditService.log(saved, actor, "assigned", null, null, oldValue, newValue, null);

        notificationService.create(
                technician,
                NotificationType.TECHNICIAN_ASSIGNED,
                "You were assigned to a request",
                "You were assigned to '" + saved.getMachine().getMachineName() + "'",
                saved);
        webhookService.dispatchAfterCommit("technician_assigned", saved);

        return RequestDto.from(saved);
    }

    /**
     * Переводит заявку в следующий статус с проверкой машины состояний, аудитом и уведомлением.
     *
     * @param id идентификатор заявки
     * @param payload целевой статус и опциональный комментарий
     * @param currentUser текущий пользователь (техник или менеджер)
     * @return обновлённая заявка
     */
    @Transactional(rollbackFor = Exception.class)
    public RequestDto updateStatus(
            UUID id, UpdateStatusPayload payload, UserPrincipal currentUser) {
        RepairRequest request = loadAuthorizedRequest(id, currentUser);

        if (currentUser.role() == Role.CLIENT) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Clients cannot change request status");
        }

        RequestStatus oldStatus = request.getStatus();
        RequestStatus nextStatus = payload.status();
        statusTransitionPolicy.validate(oldStatus, nextStatus, payload.comment());

        request.setStatus(nextStatus);
        RepairRequest saved = requestRepository.save(request);
        User actor = userRepository.getReferenceById(currentUser.id());

        auditService.log(
                saved,
                actor,
                "status_change",
                oldStatus.getValue(),
                nextStatus.getValue(),
                null,
                null,
                trimToNull(payload.comment()));

        notificationService.create(
                saved.getClient(),
                NotificationType.STATUS_CHANGED,
                "Request status changed",
                "Request '"
                        + saved.getMachine().getMachineName()
                        + "' moved to '"
                        + nextStatus.getValue()
                        + "'",
                saved);
        webhookService.dispatchAfterCommit("status_changed", saved);

        return RequestDto.from(saved);
    }

    /**
     * Полностью заменяет редактируемые поля заявки (идемпотентная операция PUT).
     *
     * @param id идентификатор заявки
     * @param payload полный набор заменяемых полей
     * @param currentUser текущий пользователь (клиентам изменение запрещено)
     * @return обновлённая заявка
     */
    @Transactional(rollbackFor = Exception.class)
    public RequestDto replace(UUID id, ReplaceRequestPayload payload, UserPrincipal currentUser) {
        RepairRequest request = loadAuthorizedRequest(id, currentUser);
        if (currentUser.role() == Role.CLIENT) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Clients cannot update requests");
        }

        User actor = userRepository.getReferenceById(currentUser.id());
        Map<String, Object> oldValues = new LinkedHashMap<>();
        oldValues.put("contact_person", request.getContactPerson());
        oldValues.put("description", request.getDescription());
        oldValues.put("internal_notes", request.getInternalNotes());

        request.setContactPerson(payload.contactPerson().trim());
        request.setDescription(payload.description().trim());
        request.setInternalNotes(trimToNull(payload.internalNotes()));

        RepairRequest saved = requestRepository.save(request);
        Map<String, Object> newValues = new LinkedHashMap<>();
        newValues.put("contact_person", saved.getContactPerson());
        newValues.put("description", saved.getDescription());
        newValues.put("internal_notes", saved.getInternalNotes());
        auditService.log(saved, actor, "request_replaced", null, null, oldValues, newValues, null);

        return RequestDto.from(saved);
    }

    /**
     * Удаляет заявку на ремонт (доступно только менеджеру, подчинённые записи удаляются каскадно).
     *
     * @param id идентификатор заявки
     * @param currentUser текущий пользователь (только {@code MANAGER})
     */
    @Transactional(rollbackFor = Exception.class)
    public void delete(UUID id, UserPrincipal currentUser) {
        if (currentUser.role() != Role.MANAGER) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only managers can delete requests");
        }
        RepairRequest request =
                requestRepository
                        .findById(id)
                        .orElseThrow(
                                () -> new ApiException(HttpStatus.NOT_FOUND, "Request not found"));
        requestRepository.delete(request);
    }

    private RepairRequest loadAuthorizedRequest(UUID id, UserPrincipal currentUser) {
        RepairRequest request =
                requestRepository
                        .findWithRelationsById(id)
                        .orElseThrow(
                                () -> new ApiException(HttpStatus.NOT_FOUND, "Request not found"));
        accessPolicy.checkCanView(currentUser, request);
        return request;
    }

    private Machine createMachine(User owner, CreateRequestPayload payload, String serial) {
        Machine machine = new Machine();
        machine.setOwner(owner);
        machine.setMachineName(payload.machineName().trim());
        machine.setMachineType(payload.machineType().trim());
        machine.setSerialNumber(serial);
        return machineRepository.save(machine);
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
