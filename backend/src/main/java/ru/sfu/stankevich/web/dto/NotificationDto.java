package ru.sfu.stankevich.web.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import ru.sfu.stankevich.domain.Notification;
import ru.sfu.stankevich.domain.enums.NotificationType;

import java.time.Instant;
import java.util.UUID;

public record NotificationDto(
        UUID id,
        UUID userId,
        NotificationType type,
        String title,
        String message,
        UUID requestId,
        @JsonProperty("is_read") boolean isRead,
        Instant createdAt
) {
    public static NotificationDto from(Notification n) {
        return new NotificationDto(
                n.getId(),
                n.getUser().getId(),
                n.getType(),
                n.getTitle(),
                n.getMessage(),
                n.getRequest() != null ? n.getRequest().getId() : null,
                n.isRead(),
                n.getCreatedAt()
        );
    }
}
