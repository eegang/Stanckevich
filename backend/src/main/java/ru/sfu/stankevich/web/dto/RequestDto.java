package ru.sfu.stankevich.web.dto;

import ru.sfu.stankevich.domain.RepairRequest;
import ru.sfu.stankevich.domain.enums.RequestStatus;

import java.time.Instant;
import java.util.UUID;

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
        Instant createdAt,
        Instant updatedAt
) {
    public static RequestDto from(RepairRequest r) {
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
                r.getInternalNotes(),
                r.getCreatedAt(),
                r.getUpdatedAt()
        );
    }
}
