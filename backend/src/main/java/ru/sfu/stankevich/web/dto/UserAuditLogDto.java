package ru.sfu.stankevich.web.dto;

import java.time.Instant;
import java.util.UUID;
import ru.sfu.stankevich.domain.UserAuditLog;

public record UserAuditLogDto(
        UUID id,
        UUID targetUserId,
        String targetUserEmail,
        UUID performedById,
        String performedByName,
        String action,
        String oldValue,
        String newValue,
        Instant createdAt) {

    public static UserAuditLogDto from(UserAuditLog entry) {
        return new UserAuditLogDto(
                entry.getId(),
                entry.getTargetUser() != null ? entry.getTargetUser().getId() : null,
                entry.getTargetUser() != null ? entry.getTargetUser().getEmail() : null,
                entry.getPerformedBy() != null ? entry.getPerformedBy().getId() : null,
                entry.getPerformedBy() != null ? entry.getPerformedBy().getFullName() : null,
                entry.getAction(),
                entry.getOldValue(),
                entry.getNewValue(),
                entry.getCreatedAt());
    }
}
