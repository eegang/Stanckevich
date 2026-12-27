package ru.sfu.stankevich.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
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
import ru.sfu.stankevich.repository.MachineRepository;
import ru.sfu.stankevich.repository.RepairRequestRepository;
import ru.sfu.stankevich.repository.RepairRequestSpecifications;
import ru.sfu.stankevich.repository.SystemAuditLogRepository;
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

    private static final int MAX_REPORT_DAYS = 366;
    private static final int MAX_REPORT_ITEMS = 1000;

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
    private final SystemAuditLogRepository systemAuditLogRepository;
    private final ObjectMapper objectMapper;
    private final AccessPolicy accessPolicy;
    private final StatusTransitionPolicy statusTransitionPolicy;
    private final AuditService auditService;
    private final NotificationService notificationService;
    private final IdempotencyService idempotencyService;
    private final WebhookService webhookService;
    private final AttachmentService attachmentService;
    private final TransactionTemplate requiredTx;
    private final TransactionTemplate requiresNewTx;

    @Autowired
    public RequestService(
            RepairRequestRepository requestRepository,
            MachineRepository machineRepository,
            UserRepository userRepository,
            CommentRepository commentRepository,
            AttachmentRepository attachmentRepository,
            AuditLogRepository auditLogRepository,
            SystemAuditLogRepository systemAuditLogRepository,
            ObjectMapper objectMapper,
            AccessPolicy accessPolicy,
            StatusTransitionPolicy statusTransitionPolicy,
            AuditService auditService,
            NotificationService notificationService,
            IdempotencyService idempotencyService,
            WebhookService webhookService,
            AttachmentService attachmentService,
            PlatformTransactionManager transactionManager) {
        this.requestRepository = requestRepository;
        this.machineRepository = machineRepository;
        this.userRepository = userRepository;
        this.commentRepository = commentRepository;
        this.attachmentRepository = attachmentRepository;
        this.auditLogRepository = auditLogRepository;
        this.systemAuditLogRepository = systemAuditLogRepository;
        this.objectMapper = objectMapper;
        this.accessPolicy = accessPolicy;
        this.statusTransitionPolicy = statusTransitionPolicy;
        this.auditService = auditService;
        this.notificationService = notificationService;
        this.idempotencyService = idempotencyService;
        this.webhookService = webhookService;
        this.attachmentService = attachmentService;
        if (transactionManager != null) {
            this.requiredTx = new TransactionTemplate(transactionManager);
            this.requiresNewTx = new TransactionTemplate(transactionManager);
            this.requiresNewTx.setPropagationBehavior(
                    TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        } else {
            this.requiredTx = null;
            this.requiresNewTx = null;
        }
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
        return list(
                page,
                limit,
                status,
                search,
                sortField,
                order,
                clientId,
                assignedTo,
                null,
                currentUser);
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
            Boolean unassigned,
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
                        currentUser, status, search, clientId, assignedTo, unassigned);
        Page<RepairRequest> result = requestRepository.findAll(spec, pageable);
        List<RequestDto> items =
                result.getContent().stream()
                        .map(req -> RequestDto.from(req, currentUser.role()))
                        .toList();
        long total = result.getTotalElements();
        int pages = total == 0 ? 0 : (int) Math.ceil((double) total / limit);

        return new PageResponse<>(items, new PageMetaDto(page, limit, total, pages));
    }

    @Transactional(readOnly = true)
    public StatusStatsDto getStats(UUID filterId, String filterType, UserPrincipal currentUser) {
        if (currentUser == null || currentUser.role() == null) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Access denied");
        }
        UUID clientId = null;
        UUID assignedTo = null;

        if (currentUser.role() == Role.CLIENT) {
            clientId = currentUser.id();
        } else if (currentUser.role() == Role.TECHNICIAN) {
            assignedTo = currentUser.id();
        } else if (currentUser.role() == Role.MANAGER) {
            if (filterId != null && filterType != null) {
                if ("client".equals(filterType)) {
                    clientId = filterId;
                } else if ("technician".equals(filterType)) {
                    assignedTo = filterId;
                } else {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid filter_type");
                }
            }
        } else {
            throw new ApiException(HttpStatus.FORBIDDEN, "Access denied");
        }

        Map<RequestStatus, Long> counts = new EnumMap<>(RequestStatus.class);
        for (Object[] row : requestRepository.countGroupedByStatus(clientId, assignedTo)) {
            counts.put((RequestStatus) row[0], ((Number) row[1]).longValue());
        }
        return StatusStatsDto.fromMap(counts);
    }

    @Transactional(readOnly = true)
    public List<PeriodReportDto.TechnicianWorkloadDto> getTechnicianWorkload(
            UserPrincipal currentUser) {
        if (currentUser == null || currentUser.role() != Role.MANAGER) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN, "Only managers can view technician workload");
        }

        List<User> activeTechnicians =
                userRepository.findAllByRoleAndActiveTrueOrderByFullNameAsc(Role.TECHNICIAN);
        Map<UUID, long[]> statsByTech = new LinkedHashMap<>();
        for (Object[] row : requestRepository.countGroupedByTechnicianAndStatus()) {
            UUID techId = (UUID) row[0];
            RequestStatus status = (RequestStatus) row[1];
            long count = ((Number) row[2]).longValue();
            long[] counters = statsByTech.computeIfAbsent(techId, ignored -> new long[3]);
            counters[0] += count;
            if (status == RequestStatus.DONE) {
                counters[2] += count;
            } else {
                counters[1] += count;
            }
        }

        List<PeriodReportDto.TechnicianWorkloadDto> workload = new ArrayList<>();
        for (User tech : activeTechnicians) {
            long[] counters = statsByTech.getOrDefault(tech.getId(), new long[3]);
            workload.add(
                    new PeriodReportDto.TechnicianWorkloadDto(
                            tech.getId(),
                            tech.getFullName(),
                            counters[0],
                            counters[1],
                            counters[2]));
        }
        return workload;
    }

    /**
     * Возвращает детальную карточку заявки с вложениями, комментариями и журналом аудита.
     *
     * @param id идентификатор заявки
     * @param currentUser текущий пользователь (для клиента скрываются внутренние заметки,
     *     внутренние комментарии и журнал аудита)
     * @return детальное представление заявки
     */
    @Transactional(readOnly = true)
    public RequestDetailDto getById(UUID id, UserPrincipal currentUser) {
        RepairRequest request = loadAuthorizedRequest(id, currentUser);
        boolean isClient = currentUser.role() == Role.CLIENT;

        List<AttachmentDto> attachments =
                attachmentRepository.findAllByRequestIdOrderByCreatedAtAsc(id).stream()
                        .map(AttachmentDto::from)
                        .toList();

        List<CommentDto> comments =
                (isClient
                                ? commentRepository
                                        .findAllByRequestIdAndInternalFalseOrderByCreatedAtAsc(id)
                                : commentRepository.findAllByRequestIdOrderByCreatedAtAsc(id))
                        .stream().map(CommentDto::from).toList();

        List<AuditLogDto> auditLogs =
                isClient
                        ? List.of()
                        : auditLogRepository.findAllByRequestIdOrderByCreatedAtDesc(id).stream()
                                .map(AuditLogDto::from)
                                .toList();

        return RequestDetailDto.from(request, attachments, comments, auditLogs, currentUser.role());
    }

    @Transactional(readOnly = true)
    public PeriodReportDto getReport(Instant from, Instant to, UserPrincipal currentUser) {
        if (currentUser == null || currentUser.role() != Role.MANAGER) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only managers can generate reports");
        }
        Instant effectiveTo = to != null ? to : Instant.now();
        Instant effectiveFrom = from != null ? from : effectiveTo.minus(30, ChronoUnit.DAYS);
        if (effectiveFrom.isAfter(effectiveTo)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid date range");
        }
        if (Duration.between(effectiveFrom, effectiveTo).compareTo(Duration.ofDays(MAX_REPORT_DAYS))
                > 0) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST, "Report date range cannot exceed 366 days");
        }

        long total = requestRepository.countByPeriod(effectiveFrom, effectiveTo);

        Map<RequestStatus, Long> statusCounts = new EnumMap<>(RequestStatus.class);
        for (Object[] row :
                requestRepository.countByPeriodGroupedByStatus(effectiveFrom, effectiveTo)) {
            statusCounts.put((RequestStatus) row[0], ((Number) row[1]).longValue());
        }

        Map<UUID, long[]> techStats = new LinkedHashMap<>();
        Map<UUID, String> techNames = new LinkedHashMap<>();
        for (Object[] row :
                requestRepository.countByPeriodGroupedByTechnicianAndStatus(
                        effectiveFrom, effectiveTo)) {
            UUID techId = (UUID) row[0];
            String techName = (String) row[1];
            RequestStatus status = (RequestStatus) row[2];
            long count = ((Number) row[3]).longValue();
            techNames.putIfAbsent(techId, techName);
            long[] counters = techStats.computeIfAbsent(techId, ignored -> new long[3]);
            counters[0] += count;
            if (status == RequestStatus.DONE) {
                counters[2] += count;
            } else {
                counters[1] += count;
            }
        }

        List<PeriodReportDto.TechnicianWorkloadDto> byTechnician = new ArrayList<>();
        for (Map.Entry<UUID, long[]> entry : techStats.entrySet()) {
            long[] c = entry.getValue();
            byTechnician.add(
                    new PeriodReportDto.TechnicianWorkloadDto(
                            entry.getKey(), techNames.get(entry.getKey()), c[0], c[1], c[2]));
        }

        List<RepairRequest> items =
                requestRepository.findAllByPeriod(
                        effectiveFrom,
                        effectiveTo,
                        null,
                        null,
                        PageRequest.of(0, MAX_REPORT_ITEMS));
        int returnedCount = items.size();
        boolean truncated = total > returnedCount;

        return new PeriodReportDto(
                effectiveFrom,
                effectiveTo,
                total,
                StatusStatsDto.fromMap(statusCounts),
                byTechnician,
                items.stream().map(req -> RequestDto.from(req, currentUser.role())).toList(),
                truncated,
                returnedCount);
    }

    public RequestDto create(CreateRequestPayload payload, UserPrincipal currentUser) {
        return create(payload, null, currentUser);
    }

    public RequestDto create(
            CreateRequestPayload payload, String idempotencyKey, UserPrincipal currentUser) {
        if (currentUser == null || currentUser.role() != Role.CLIENT) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only clients can create requests");
        }

        String normalizedKey = idempotencyService.normalizeAndValidateKey(idempotencyKey);
        String payloadHash = computeCreatePayloadHash(payload);

        if (normalizedKey != null) {
            Optional<RequestDto> existing =
                    findIdempotentReplay(currentUser, normalizedKey, payloadHash);
            if (existing.isPresent()) {
                return existing.get();
            }
        }

        try {
            return executeInTransaction(
                    () -> createInTransaction(payload, normalizedKey, payloadHash, currentUser));
        } catch (DataIntegrityViolationException ex) {
            if (normalizedKey != null) {
                Optional<RequestDto> existing =
                        findIdempotentReplay(currentUser, normalizedKey, payloadHash);
                if (existing.isPresent()) {
                    return existing.get();
                }
            }
            throw ex;
        }
    }

    private RequestDto createInTransaction(
            CreateRequestPayload payload,
            String normalizedKey,
            String payloadHash,
            UserPrincipal currentUser) {
        if (normalizedKey != null) {
            Optional<UUID> existingId =
                    idempotencyService.find(currentUser.id(), normalizedKey, payloadHash);
            if (existingId.isPresent()) {
                Optional<RepairRequest> existing =
                        requestRepository.findWithRelationsById(existingId.get());
                if (existing.isPresent()) {
                    return RequestDto.from(existing.get(), currentUser.role());
                }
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
        Machine machine = resolveMachine(client, payload, serial);

        RepairRequest request = new RepairRequest();
        request.setClient(client);
        request.setMachine(machine);
        request.setContactPerson(payload.contactPerson().trim());
        request.setDescription(payload.description().trim());
        request.setStatus(RequestStatus.NEW);

        RepairRequest saved = requestRepository.saveAndFlush(request);

        Map<String, Object> createdSnapshot = new LinkedHashMap<>();
        createdSnapshot.put("machine_name", machine.getMachineName());
        createdSnapshot.put("machine_type", machine.getMachineType());
        createdSnapshot.put("status", RequestStatus.NEW.getValue());
        auditService.log(
                saved,
                client,
                "request_created",
                null,
                RequestStatus.NEW.getValue(),
                null,
                createdSnapshot,
                null);

        String message =
                client.getFullName() + " создал заявку на «" + machine.getMachineName() + "»";
        for (User manager : userRepository.findAllByRoleAndActiveTrue(Role.MANAGER)) {
            notificationService.create(
                    manager, NotificationType.REQUEST_CREATED, "Новая заявка", message, saved);
        }

        if (normalizedKey != null) {
            idempotencyService.record(currentUser.id(), normalizedKey, payloadHash, saved.getId());
        }
        webhookService.dispatchAfterCommit("request_created", saved);

        return RequestDto.from(saved, currentUser.role());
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
        assertVersionMatches(request, payload.version());
        if (request.getStatus() == RequestStatus.DONE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Cannot modify a completed request");
        }

        User actor = userRepository.getReferenceById(currentUser.id());
        Map<String, Object> oldValues = new LinkedHashMap<>();
        Map<String, Object> newValues = new LinkedHashMap<>();

        RequestStatus previousStatus = request.getStatus();
        boolean statusChanged = false;
        User newlyAssignedTechnician = null;

        if (payload.assignedTo() != null) {
            if (currentUser.role() != Role.MANAGER) {
                throw new ApiException(
                        HttpStatus.FORBIDDEN, "Only managers can assign technicians");
            }
            // P4: Cannot assign technician to a completed request
            if (previousStatus == RequestStatus.DONE || request.getStatus() == RequestStatus.DONE) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST, "Cannot assign technician to a completed request");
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
            if (!Objects.equals(previousId, technician.getId())) {
                newlyAssignedTechnician = technician;
            }
            // M5: Match assign() behavior when assigning technician to a NEW request
            if (payload.status() == null && request.getStatus() == RequestStatus.NEW) {
                statusTransitionPolicy.validate(RequestStatus.NEW, RequestStatus.IN_PROGRESS, null);
                oldValues.put("status", RequestStatus.NEW.getValue());
                newValues.put("status", RequestStatus.IN_PROGRESS.getValue());
                request.setStatus(RequestStatus.IN_PROGRESS);
                statusChanged = true;
            }
        }

        if (payload.status() != null && payload.status() != previousStatus) {
            // P3: Enforce state machine even on PATCH
            statusTransitionPolicy.validate(previousStatus, payload.status(), payload.comment());
            requireAssignedTechnicianForTransition(request, payload.status());
            oldValues.put("status", previousStatus.getValue());
            newValues.put("status", payload.status().getValue());
            request.setStatus(payload.status());
            statusChanged = true;
        }

        if (payload.internalNotes() != null) {
            oldValues.put("internal_notes", request.getInternalNotes());
            newValues.put("internal_notes", payload.internalNotes());
            request.setInternalNotes(payload.internalNotes());
        }

        RepairRequest saved = requestRepository.saveAndFlush(request);
        if (!newValues.isEmpty()) {
            auditService.log(
                    saved,
                    actor,
                    "request_updated",
                    statusChanged ? previousStatus.getValue() : null,
                    statusChanged ? saved.getStatus().getValue() : null,
                    oldValues,
                    newValues,
                    trimToNull(payload.comment()));
        }

        if (statusChanged) {
            notifyAndDispatchStatusChanged(saved);
        }
        if (newlyAssignedTechnician != null) {
            notifyAndDispatchTechnicianAssigned(saved, newlyAssignedTechnician);
        }

        return RequestDto.from(saved, currentUser.role());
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
        assertVersionMatches(request, payload.version());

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
        RequestStatus oldStatus = request.getStatus();
        RequestStatus nextStatus = oldStatus;
        if (oldStatus == RequestStatus.NEW) {
            statusTransitionPolicy.validate(oldStatus, RequestStatus.IN_PROGRESS, null);
            nextStatus = RequestStatus.IN_PROGRESS;
            request.setStatus(nextStatus);
        }

        request.setAssignedTo(technician);

        RepairRequest saved = requestRepository.saveAndFlush(request);
        User actor = userRepository.getReferenceById(currentUser.id());

        Map<String, Object> oldValue = new LinkedHashMap<>();
        oldValue.put("assigned_to", previousAssignee);
        oldValue.put("status", oldStatus.getValue());
        Map<String, Object> newValue = new LinkedHashMap<>();
        newValue.put("assigned_to", technician.getId().toString());
        newValue.put("status", nextStatus.getValue());

        auditService.log(
                saved,
                actor,
                "assigned",
                oldStatus.getValue(),
                nextStatus.getValue(),
                oldValue,
                newValue,
                null);

        notifyAndDispatchTechnicianAssigned(saved, technician);
        if (oldStatus != nextStatus) {
            notifyAndDispatchStatusChanged(saved);
        }

        return RequestDto.from(saved, currentUser.role());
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
        assertVersionMatches(request, payload.version());

        RequestStatus oldStatus = request.getStatus();
        RequestStatus nextStatus = payload.status();
        statusTransitionPolicy.validate(oldStatus, nextStatus, payload.comment());
        requireAssignedTechnicianForTransition(request, nextStatus);

        request.setStatus(nextStatus);
        RepairRequest saved = requestRepository.saveAndFlush(request);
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

        notifyAndDispatchStatusChanged(saved);

        return RequestDto.from(saved, currentUser.role());
    }

    /**
     * Полностью заменяет редактируемые поля заявки (идемпотентная операция PUT).
     *
     * @param id идентификатор заявки
     * @param payload полный набор заменяемых полей
     * @param currentUser текущий пользователь (клиентам изменение запрещено; техник не может менять
     *     клиентские поля contact_person и description)
     * @return обновлённая заявка
     */
    @Transactional(rollbackFor = Exception.class)
    public RequestDto replace(UUID id, ReplaceRequestPayload payload, UserPrincipal currentUser) {
        RepairRequest request = loadAuthorizedRequest(id, currentUser);
        if (currentUser.role() == Role.CLIENT) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Clients cannot update requests");
        }
        assertVersionMatches(request, payload.version());
        if (request.getStatus() == RequestStatus.DONE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Cannot modify a completed request");
        }

        String nextContactPerson = payload.contactPerson().trim();
        String nextDescription = payload.description().trim();
        if (currentUser.role() == Role.TECHNICIAN
                && (!Objects.equals(nextContactPerson, request.getContactPerson())
                        || !Objects.equals(nextDescription, request.getDescription()))) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "Technicians cannot modify contact person or description");
        }

        User actor = userRepository.getReferenceById(currentUser.id());
        Map<String, Object> oldValues = new LinkedHashMap<>();
        oldValues.put("contact_person", request.getContactPerson());
        oldValues.put("description", request.getDescription());
        oldValues.put("internal_notes", request.getInternalNotes());

        request.setContactPerson(nextContactPerson);
        request.setDescription(nextDescription);
        request.setInternalNotes(trimToNull(payload.internalNotes()));

        RepairRequest saved = requestRepository.saveAndFlush(request);
        Map<String, Object> newValues = new LinkedHashMap<>();
        newValues.put("contact_person", saved.getContactPerson());
        newValues.put("description", saved.getDescription());
        newValues.put("internal_notes", saved.getInternalNotes());
        auditService.log(saved, actor, "request_replaced", null, null, oldValues, newValues, null);

        return RequestDto.from(saved, currentUser.role());
    }

    /**
     * Удаляет заявку на ремонт (доступно только менеджеру, подчинённые записи удаляются каскадно,
     * физические файлы вложений удаляются после фиксации транзакции).
     *
     * @param id идентификатор заявки
     * @param currentUser текущий пользователь (только {@code MANAGER})
     */
    @Transactional(rollbackFor = Exception.class)
    public void delete(UUID id, UserPrincipal currentUser) {
        if (currentUser.role() != Role.MANAGER) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only managers can delete requests");
        }
        // H-1: Serialize delete with attachment upload via pessimistic row lock
        RepairRequest request =
                requestRepository
                        .findByIdForUpdate(id)
                        .orElseThrow(
                                () -> new ApiException(HttpStatus.NOT_FOUND, "Request not found"));

        // H-1: Persist immutable deletion snapshot before CASCADE wipes request audit_logs
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("id", request.getId().toString());
        snapshot.put(
                "client_id",
                request.getClient() != null ? request.getClient().getId().toString() : null);
        snapshot.put(
                "machine_id",
                request.getMachine() != null ? request.getMachine().getId().toString() : null);
        snapshot.put(
                "machine_name",
                request.getMachine() != null ? request.getMachine().getMachineName() : null);
        snapshot.put(
                "assigned_to",
                request.getAssignedTo() != null
                        ? request.getAssignedTo().getId().toString()
                        : null);
        snapshot.put("status", request.getStatus() != null ? request.getStatus().getValue() : null);
        snapshot.put("contact_person", request.getContactPerson());
        snapshot.put("description", request.getDescription());

        SystemAuditLog deletionLog = new SystemAuditLog();
        deletionLog.setEntityType("repair_request");
        deletionLog.setEntityId(request.getId());
        deletionLog.setPerformedBy(userRepository.getReferenceById(currentUser.id()));
        deletionLog.setAction("request_deleted");
        deletionLog.setSnapshot(toJson(snapshot));
        systemAuditLogRepository.save(deletionLog);

        attachmentService.deleteFilesForRequest(id);
        requestRepository.delete(request);
    }

    private void requireAssignedTechnicianForTransition(
            RepairRequest request, RequestStatus targetStatus) {
        if ((targetStatus == RequestStatus.IN_PROGRESS || targetStatus == RequestStatus.DONE)
                && request.getAssignedTo() == null) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "Technician must be assigned before starting or completing request");
        }
    }

    private String toJson(Map<String, ?> map) {
        try {
            return objectMapper.writeValueAsString(map);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize deletion audit snapshot", ex);
        }
    }

    private void assertVersionMatches(RepairRequest request, Long expectedVersion) {
        if (expectedVersion == null) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "Version is required");
        }
        if (!Objects.equals(request.getVersion(), expectedVersion)) {
            throw new ApiException(HttpStatus.CONFLICT, "Request was modified by another user");
        }
    }

    private void notifyAndDispatchStatusChanged(RepairRequest saved) {
        notificationService.create(
                saved.getClient(),
                NotificationType.STATUS_CHANGED,
                "Статус заявки изменён",
                "Заявка «"
                        + saved.getMachine().getMachineName()
                        + "» переведена в статус «"
                        + statusLabelRu(saved.getStatus())
                        + "»",
                saved);
        webhookService.dispatchAfterCommit("status_changed", saved);
    }

    private void notifyAndDispatchTechnicianAssigned(RepairRequest saved, User technician) {
        notificationService.create(
                technician,
                NotificationType.TECHNICIAN_ASSIGNED,
                "Назначена заявка",
                "Вам назначена заявка на «" + saved.getMachine().getMachineName() + "»",
                saved);
        webhookService.dispatchAfterCommit("technician_assigned", saved);
    }

    private String statusLabelRu(RequestStatus status) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case NEW -> "Новая";
            case IN_PROGRESS -> "В работе";
            case PAUSED -> "На паузе";
            case DONE -> "Готово";
        };
    }

    private Optional<RequestDto> findIdempotentReplay(
            UserPrincipal currentUser, String normalizedKey, String payloadHash) {
        return executeInTransaction(
                () -> {
                    Optional<UUID> existingId =
                            idempotencyService.find(currentUser.id(), normalizedKey, payloadHash);
                    if (existingId.isEmpty()) {
                        return Optional.empty();
                    }
                    return requestRepository
                            .findWithRelationsById(existingId.get())
                            .map(existing -> RequestDto.from(existing, currentUser.role()));
                });
    }

    private String computeCreatePayloadHash(CreateRequestPayload payload) {
        return idempotencyService.hashPayload(
                payload.machineName().trim(),
                payload.machineType().trim(),
                trimToNull(payload.serialNumber()),
                payload.description().trim(),
                payload.contactPerson().trim());
    }

    private RepairRequest loadAuthorizedRequest(UUID id, UserPrincipal currentUser) {
        RepairRequest request =
                requestRepository
                        .findWithRelationsById(id)
                        .orElseThrow(
                                () -> new ApiException(HttpStatus.NOT_FOUND, "Request not found"));
        accessPolicy.checkCanViewOrNotFound(currentUser, request);
        return request;
    }

    private Machine resolveMachine(User client, CreateRequestPayload payload, String serial) {
        String machineName = payload.machineName().trim();
        String machineType = payload.machineType().trim();

        if (serial == null) {
            return machineRepository
                    .findFirstByOwnerIdAndSerialNumberIsNullAndMachineNameIgnoreCaseAndMachineTypeIgnoreCase(
                            client.getId(), machineName, machineType)
                    .orElseGet(() -> createMachine(client, machineName, machineType, null));
        }

        Optional<Machine> existing =
                machineRepository.findByOwnerIdAndSerialNumber(client.getId(), serial);
        if (existing.isPresent()) {
            return assertMatchingMachineMetadata(existing.get(), machineName, machineType);
        }

        try {
            Machine created =
                    executeInNewTransaction(
                            () -> {
                                User ownerRef =
                                        requiresNewTx != null
                                                ? userRepository.getReferenceById(client.getId())
                                                : client;
                                Machine machine = new Machine();
                                machine.setOwner(ownerRef);
                                machine.setMachineName(machineName);
                                machine.setMachineType(machineType);
                                machine.setSerialNumber(serial);
                                return machineRepository.saveAndFlush(machine);
                            });
            if (requiresNewTx != null && created != null && created.getId() != null) {
                return machineRepository.findById(created.getId()).orElse(created);
            }
            return created;
        } catch (DataIntegrityViolationException ex) {
            Machine winner =
                    machineRepository
                            .findByOwnerIdAndSerialNumber(client.getId(), serial)
                            .orElseThrow(() -> ex);
            return assertMatchingMachineMetadata(winner, machineName, machineType);
        }
    }

    private Machine assertMatchingMachineMetadata(
            Machine machine, String machineName, String machineType) {
        if (!machine.getMachineName().equalsIgnoreCase(machineName)
                || !machine.getMachineType().equalsIgnoreCase(machineType)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "Machine with this serial number already exists with different name or type");
        }
        return machine;
    }

    private Machine createMachine(
            User owner, String machineName, String machineType, String serial) {
        Machine machine = new Machine();
        machine.setOwner(owner);
        machine.setMachineName(machineName);
        machine.setMachineType(machineType);
        machine.setSerialNumber(serial);
        return machineRepository.save(machine);
    }

    private <T> T executeInTransaction(Supplier<T> action) {
        if (requiredTx == null) {
            return action.get();
        }
        return requiredTx.execute(status -> action.get());
    }

    private <T> T executeInNewTransaction(Supplier<T> action) {
        if (requiresNewTx == null) {
            return action.get();
        }
        return requiresNewTx.execute(status -> action.get());
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
