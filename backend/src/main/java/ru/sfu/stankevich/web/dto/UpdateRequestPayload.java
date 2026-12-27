package ru.sfu.stankevich.web.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import ru.sfu.stankevich.domain.enums.RequestStatus;

public record UpdateRequestPayload(
        RequestStatus status,
        UUID assignedTo,
        @Size(max = 5000, message = "Internal notes are too long") String internalNotes,
        @Size(max = 2000, message = "Comment is too long") String comment,
        @NotNull(message = "Version is required") Long version) {

    public UpdateRequestPayload(RequestStatus status, UUID assignedTo, String internalNotes) {
        this(status, assignedTo, internalNotes, null, null);
    }

    public UpdateRequestPayload(
            RequestStatus status, UUID assignedTo, String internalNotes, String comment) {
        this(status, assignedTo, internalNotes, comment, null);
    }
}
