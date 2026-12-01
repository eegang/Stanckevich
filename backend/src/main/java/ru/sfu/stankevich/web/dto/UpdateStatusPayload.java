package ru.sfu.stankevich.web.dto;

import jakarta.validation.constraints.NotNull;
import ru.sfu.stankevich.domain.enums.RequestStatus;

public record UpdateStatusPayload(
        @NotNull(message = "Status is required")
        RequestStatus status,
        String comment
) {
}
