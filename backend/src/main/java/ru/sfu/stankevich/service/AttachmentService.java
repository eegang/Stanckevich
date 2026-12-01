package ru.sfu.stankevich.service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import ru.sfu.stankevich.config.AppProperties;
import ru.sfu.stankevich.domain.Attachment;
import ru.sfu.stankevich.domain.RepairRequest;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.error.ApiException;
import ru.sfu.stankevich.repository.AttachmentRepository;
import ru.sfu.stankevich.repository.AuditLogRepository;
import ru.sfu.stankevich.repository.RepairRequestRepository;
import ru.sfu.stankevich.repository.UserRepository;
import ru.sfu.stankevich.security.UserPrincipal;
import ru.sfu.stankevich.web.dto.AttachmentDto;
import ru.sfu.stankevich.web.dto.AuditLogDto;

@Service
public class AttachmentService {

    private static final Set<String> ALLOWED_CONTENT_TYPES =
            Set.of("image/jpeg", "image/png", "image/webp", "application/pdf");

    private static final Map<String, String> EXTENSION_BY_MIME =
            Map.of(
                    "image/jpeg", ".jpg",
                    "image/png", ".png",
                    "image/webp", ".webp",
                    "application/pdf", ".pdf");

    private final Path uploadDir;
    private final AttachmentRepository attachmentRepository;
    private final AuditLogRepository auditLogRepository;
    private final RepairRequestRepository requestRepository;
    private final UserRepository userRepository;
    private final AccessPolicy accessPolicy;
    private final AuditService auditService;

    public AttachmentService(
            AppProperties properties,
            AttachmentRepository attachmentRepository,
            AuditLogRepository auditLogRepository,
            RepairRequestRepository requestRepository,
            UserRepository userRepository,
            AccessPolicy accessPolicy,
            AuditService auditService) {
        this.uploadDir =
                Paths.get(properties.getStorage().getUploadDir()).toAbsolutePath().normalize();
        this.attachmentRepository = attachmentRepository;
        this.auditLogRepository = auditLogRepository;
        this.requestRepository = requestRepository;
        this.userRepository = userRepository;
        this.accessPolicy = accessPolicy;
        this.auditService = auditService;
    }

    @Transactional
    public AttachmentDto upload(UUID requestId, MultipartFile file, UserPrincipal currentUser) {
        RepairRequest request =
                requestRepository
                        .findWithRelationsById(requestId)
                        .orElseThrow(
                                () -> new ApiException(HttpStatus.NOT_FOUND, "Request not found"));
        accessPolicy.checkCanView(currentUser, request);

        if (file == null || file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "File is empty");
        }

        String contentType = file.getContentType();
        if (contentType == null
                || !ALLOWED_CONTENT_TYPES.contains(contentType.toLowerCase(Locale.ROOT))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Unsupported file type");
        }

        String normalizedMime = contentType.toLowerCase(Locale.ROOT);
        String extension = extractSafeExtension(file.getOriginalFilename(), normalizedMime);
        String uniqueFilename = UUID.randomUUID() + extension;

        try {
            Files.createDirectories(uploadDir);
            Path target = uploadDir.resolve(uniqueFilename).normalize();
            if (!target.startsWith(uploadDir)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid file path");
            }
            try (InputStream inputStream = file.getInputStream()) {
                Files.copy(inputStream, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to store uploaded file", ex);
        }

        Attachment attachment = new Attachment();
        attachment.setRequest(request);
        attachment.setFileName(
                file.getOriginalFilename() != null ? file.getOriginalFilename() : "unknown");
        attachment.setFileType(normalizedMime);
        attachment.setFileSize((int) file.getSize());
        attachment.setUrl("/uploads/" + uniqueFilename);

        Attachment saved = attachmentRepository.save(attachment);
        User actor = userRepository.getReferenceById(currentUser.id());
        auditService.log(
                request,
                actor,
                "attachment_uploaded",
                null,
                null,
                null,
                Map.of("file_name", saved.getFileName(), "url", saved.getUrl()),
                null);

        return AttachmentDto.from(saved);
    }

    @Transactional(readOnly = true)
    public List<AttachmentDto> listAttachments(UUID requestId, UserPrincipal currentUser) {
        RepairRequest request =
                requestRepository
                        .findWithRelationsById(requestId)
                        .orElseThrow(
                                () -> new ApiException(HttpStatus.NOT_FOUND, "Request not found"));
        accessPolicy.checkCanView(currentUser, request);

        return attachmentRepository.findAllByRequestIdOrderByCreatedAtAsc(requestId).stream()
                .map(AttachmentDto::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<AuditLogDto> listAuditLogs(UUID requestId, UserPrincipal currentUser) {
        RepairRequest request =
                requestRepository
                        .findWithRelationsById(requestId)
                        .orElseThrow(
                                () -> new ApiException(HttpStatus.NOT_FOUND, "Request not found"));
        accessPolicy.checkCanView(currentUser, request);

        return auditLogRepository.findAllByRequestIdOrderByCreatedAtDesc(requestId).stream()
                .map(AuditLogDto::from)
                .toList();
    }

    private String extractSafeExtension(String originalFilename, String mime) {
        if (originalFilename != null) {
            int dot = originalFilename.lastIndexOf('.');
            if (dot >= 0 && dot < originalFilename.length() - 1) {
                String ext = originalFilename.substring(dot).toLowerCase(Locale.ROOT);
                if (ext.matches("^\\.[a-z0-9]{1,8}$")) {
                    return ext;
                }
            }
        }
        return EXTENSION_BY_MIME.getOrDefault(mime, ".bin");
    }
}
