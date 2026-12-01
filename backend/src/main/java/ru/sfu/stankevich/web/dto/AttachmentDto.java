package ru.sfu.stankevich.web.dto;

import ru.sfu.stankevich.domain.Attachment;

import java.time.Instant;
import java.util.UUID;

public record AttachmentDto(
        UUID id,
        UUID requestId,
        String fileName,
        String fileType,
        int fileSize,
        String url,
        Instant createdAt
) {
    public static AttachmentDto from(Attachment a) {
        return new AttachmentDto(
                a.getId(),
                a.getRequest().getId(),
                a.getFileName(),
                a.getFileType(),
                a.getFileSize(),
                a.getUrl(),
                a.getCreatedAt()
        );
    }
}
