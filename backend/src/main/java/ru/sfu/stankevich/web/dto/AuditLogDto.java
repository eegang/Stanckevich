package ru.sfu.stankevich.web.dto;

import ru.sfu.stankevich.domain.AuditLog;
import ru.sfu.stankevich.domain.enums.Role;

import java.time.Instant;
import java.util.UUID;

public record AuditLogDto(
        UUID id,
        UUID requestId,
        AuditActorDto actor,
        String action,
        String oldStatus,
        String newStatus,
        String oldValue,
        String newValue,
        String comment,
        Instant createdAt
) {
    public record AuditActorDto(String fullName, Role role) {
    }

    public static AuditLogDto from(AuditLog log) {
        return new AuditLogDto(
                log.getId(),
                log.getRequest().getId(),
                new AuditActorDto(
                        log.getPerformedBy().getFullName(),
                        log.getPerformedBy().getRole()
                ),
                log.getAction(),
                log.getOldStatus(),
                log.getNewStatus(),
                log.getOldValue(),
                log.getNewValue(),
                log.getComment(),
                log.getCreatedAt()
        );
    }
}
