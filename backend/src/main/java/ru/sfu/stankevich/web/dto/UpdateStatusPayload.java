package ru.sfu.stankevich.web.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import ru.sfu.stankevich.domain.enums.RequestStatus;

public record UpdateStatusPayload(
        @NotNull(message = "Status is required") RequestStatus status,
        @Size(max = 2000, message = "Comment is too long") String comment,
        @NotNull(message = "Version is required") Long version) {

    public UpdateStatusPayload(RequestStatus status, String comment) {
        this(status, comment, null);
    }
}
