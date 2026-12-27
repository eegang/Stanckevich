package ru.sfu.stankevich.web.dto;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record AssignTechnicianPayload(
        @NotNull(message = "Technician ID is required") UUID technicianId,
        @NotNull(message = "Version is required") Long version) {

    public AssignTechnicianPayload(UUID technicianId) {
        this(technicianId, null);
    }
}
