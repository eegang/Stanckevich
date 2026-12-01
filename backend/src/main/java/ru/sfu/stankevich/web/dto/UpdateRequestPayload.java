package ru.sfu.stankevich.web.dto;

import java.util.UUID;
import ru.sfu.stankevich.domain.enums.RequestStatus;

public record UpdateRequestPayload(RequestStatus status, UUID assignedTo, String internalNotes) {}
