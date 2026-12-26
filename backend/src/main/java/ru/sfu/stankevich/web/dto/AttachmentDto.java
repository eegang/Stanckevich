package ru.sfu.stankevich.web.dto;

import java.time.Instant;
import java.util.UUID;
import ru.sfu.stankevich.domain.Attachment;

public record AttachmentDto(
        UUID id,
        UUID requestId,
        String fileName,
        String fileType,
        int fileSize,
        String url,
        Instant createdAt) {
    public static AttachmentDto from(Attachment a) {
        UUID requestId = a.getRequest().getId();
        UUID attachmentId = a.getId();
        String downloadUrl =
                attachmentId != null && requestId != null
                        ? "/requests/" + requestId + "/attachments/" + attachmentId + "/download"
                        : a.getUrl();
        return new AttachmentDto(
                attachmentId,
                requestId,
                a.getFileName(),
                a.getFileType(),
                a.getFileSize(),
                downloadUrl,
                a.getCreatedAt());
    }
}
