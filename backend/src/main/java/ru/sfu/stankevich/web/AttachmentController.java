package ru.sfu.stankevich.web;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import ru.sfu.stankevich.security.UserPrincipal;
import ru.sfu.stankevich.service.AttachmentService;
import ru.sfu.stankevich.web.dto.AttachmentDto;
import ru.sfu.stankevich.web.dto.AuditLogDto;

@RestController
@RequestMapping("/requests/{requestId}")
public class AttachmentController {

    private final AttachmentService attachmentService;

    public AttachmentController(AttachmentService attachmentService) {
        this.attachmentService = attachmentService;
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public AttachmentDto upload(
            @PathVariable UUID requestId,
            @RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        return attachmentService.upload(requestId, file, currentUser);
    }

    @GetMapping("/attachments")
    public List<AttachmentDto> getAttachments(
            @PathVariable UUID requestId, @AuthenticationPrincipal UserPrincipal currentUser) {
        return attachmentService.listAttachments(requestId, currentUser);
    }

    @GetMapping("/attachments/{attachmentId}/download")
    public ResponseEntity<Resource> downloadAttachment(
            @PathVariable UUID requestId,
            @PathVariable UUID attachmentId,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        AttachmentService.DownloadedAttachment downloaded =
                attachmentService.loadAttachmentFile(requestId, attachmentId, currentUser);

        ContentDisposition disposition =
                MediaType.APPLICATION_PDF_VALUE.equals(downloaded.contentType())
                        ? ContentDisposition.attachment()
                                .filename(downloaded.fileName(), StandardCharsets.UTF_8)
                                .build()
                        : ContentDisposition.inline()
                                .filename(downloaded.fileName(), StandardCharsets.UTF_8)
                                .build();

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(downloaded.contentType()))
                .contentLength(downloaded.contentLength())
                .header("X-Content-Type-Options", "nosniff")
                .header("Cache-Control", "private, no-store")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(downloaded.resource());
    }

    @GetMapping("/audit")
    public List<AuditLogDto> getAuditLogs(
            @PathVariable UUID requestId, @AuthenticationPrincipal UserPrincipal currentUser) {
        return attachmentService.listAuditLogs(requestId, currentUser);
    }
}
