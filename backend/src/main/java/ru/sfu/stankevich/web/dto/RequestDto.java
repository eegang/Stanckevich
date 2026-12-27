package ru.sfu.stankevich.web.dto;

import java.time.Instant;
import java.util.UUID;
import ru.sfu.stankevich.domain.RepairRequest;
import ru.sfu.stankevich.domain.enums.RequestStatus;
import ru.sfu.stankevich.domain.enums.Role;

public record RequestDto(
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
        Instant updatedAt) {

    public static RequestDto from(RepairRequest r) {
        return from(r, Role.MANAGER);
    }

    public static RequestDto from(RepairRequest r, Role viewerRole) {
        String visibleInternalNotes = viewerRole == Role.CLIENT ? null : r.getInternalNotes();
        return new RequestDto(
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
                r.getUpdatedAt());
    }
}
