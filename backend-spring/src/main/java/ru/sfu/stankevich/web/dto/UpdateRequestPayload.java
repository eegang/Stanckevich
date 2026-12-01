package ru.sfu.stankevich.web.dto;

import ru.sfu.stankevich.domain.enums.RequestStatus;

import java.util.UUID;

public record UpdateRequestPayload(
        RequestStatus status,
        UUID assignedTo,
        String internalNotes
) {
}
