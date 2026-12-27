package ru.sfu.stankevich.web.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import ru.sfu.stankevich.domain.RepairRequest;
import ru.sfu.stankevich.domain.enums.RequestStatus;
import ru.sfu.stankevich.domain.enums.Role;

public record RequestDetailDto(
        UUID id,
        UUID clientId,
        String clientName,
        String machineName,
        String machineType,
        String serialNumber,
        String description,
        String contactPerson,
        RequestStatus status,
        UUID assignedTo,
        String assignedTechnicianName,
        String internalNotes,
        Long version,
        Instant createdAt,
        Instant updatedAt,
        List<AttachmentDto> attachments,
        List<CommentDto> comments,
        List<AuditLogDto> auditLogs) {

    public RequestDetailDto {
        attachments = attachments == null ? List.of() : List.copyOf(attachments);
        comments = comments == null ? List.of() : List.copyOf(comments);
        auditLogs = auditLogs == null ? List.of() : List.copyOf(auditLogs);
    }

    public static RequestDetailDto from(
            RepairRequest r,
            List<AttachmentDto> attachments,
            List<CommentDto> comments,
            List<AuditLogDto> auditLogs) {
        return from(r, attachments, comments, auditLogs, Role.MANAGER);
    }

    public static RequestDetailDto from(
            RepairRequest r,
            List<AttachmentDto> attachments,
            List<CommentDto> comments,
            List<AuditLogDto> auditLogs,
            Role viewerRole) {
        boolean isClient = viewerRole == Role.CLIENT;
        String visibleInternalNotes = isClient ? null : r.getInternalNotes();
        List<AuditLogDto> visibleAuditLogs = isClient ? List.of() : auditLogs;
        return new RequestDetailDto(
                r.getId(),
                r.getClient().getId(),
                r.getClient().getFullName(),
                r.getMachine().getMachineName(),
                r.getMachine().getMachineType(),
                r.getMachine().getSerialNumber(),
                r.getDescription(),
                r.getContactPerson(),
                r.getStatus(),
                r.getAssignedTo() != null ? r.getAssignedTo().getId() : null,
                r.getAssignedTo() != null ? r.getAssignedTo().getFullName() : null,
                visibleInternalNotes,
                r.getVersion(),
                r.getCreatedAt(),
                r.getUpdatedAt(),
                attachments,
                comments,
                visibleAuditLogs);
    }
}
