package ru.sfu.stankevich.service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import ru.sfu.stankevich.config.AppProperties;
import ru.sfu.stankevich.domain.Attachment;
import ru.sfu.stankevich.domain.RepairRequest;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.enums.RequestStatus;
import ru.sfu.stankevich.domain.enums.Role;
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

    public static final long MAX_FILE_SIZE_BYTES = 10L * 1024 * 1024;
    public static final int MAX_ATTACHMENTS_PER_REQUEST = 10;

    private static final Logger LOG = LoggerFactory.getLogger(AttachmentService.class);
    private static final int MAX_FILENAME_LENGTH = 255;
    private static final int MAGIC_HEADER_LENGTH = 12;
    private static final int IO_BUFFER_SIZE = 8192;
    private static final String UPLOAD_URL_PREFIX = "/uploads/";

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

    public record DownloadedAttachment(
            Resource resource, String fileName, String contentType, long contentLength) {}

    @Transactional
    public AttachmentDto upload(UUID requestId, MultipartFile file, UserPrincipal currentUser) {
        RepairRequest request =
                requestRepository
                        .findByIdForUpdate(requestId)
                        .orElseThrow(
                                () -> new ApiException(HttpStatus.NOT_FOUND, "Request not found"));
        accessPolicy.checkCanView(currentUser, request);

        if (request.getStatus() == RequestStatus.DONE) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST, "Cannot upload attachments to a completed request");
        }
        if (attachmentRepository.findAllByRequestIdOrderByCreatedAtAsc(requestId).size()
                >= MAX_ATTACHMENTS_PER_REQUEST) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "Maximum number of attachments per request ("
                            + MAX_ATTACHMENTS_PER_REQUEST
                            + ") exceeded");
        }

        if (file == null || file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "File is empty");
        }
        if (file.getSize() > MAX_FILE_SIZE_BYTES) {
            throw new ApiException(
                    HttpStatus.PAYLOAD_TOO_LARGE, "File size exceeds maximum limit of 10MB");
        }

        String contentType = file.getContentType();
        if (contentType == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Unsupported file type");
        }
        String normalizedMime = contentType.toLowerCase(Locale.ROOT).trim();
        if (!ALLOWED_CONTENT_TYPES.contains(normalizedMime)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Unsupported file type");
        }

        String extension = EXTENSION_BY_MIME.get(normalizedMime);
        if (extension == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Unsupported file type");
        }

        String sanitizedFileName = sanitizeFileName(file.getOriginalFilename(), extension);
        String uniqueFilename = UUID.randomUUID() + extension;
        Path target = uploadDir.resolve(uniqueFilename).normalize();
        if (!target.startsWith(uploadDir)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid file path");
        }

        long writtenBytes = validateAndStoreFile(file, normalizedMime, target);
        registerRollbackCleanup(target);

        try {
            Attachment attachment = new Attachment();
            attachment.setId(UUID.randomUUID());
            attachment.setRequest(request);
            attachment.setFileName(sanitizedFileName);
            attachment.setFileType(normalizedMime);
            attachment.setFileSize((int) writtenBytes);
            attachment.setUrl(UPLOAD_URL_PREFIX + uniqueFilename);

            Attachment saved = attachmentRepository.save(attachment);
            AttachmentDto dto = AttachmentDto.from(saved);

            User actor = userRepository.getReferenceById(currentUser.id());
            auditService.log(
                    request,
                    actor,
                    "attachment_uploaded",
                    null,
                    null,
                    null,
                    Map.of("file_name", saved.getFileName(), "url", dto.url()),
                    null);

            return dto;
        } catch (RuntimeException | Error ex) {
            deleteQuietly(target);
            throw ex;
        }
    }

    @Transactional(readOnly = true)
    public DownloadedAttachment loadAttachmentFile(
            UUID requestId, UUID attachmentId, UserPrincipal currentUser) {
        RepairRequest request =
                requestRepository
                        .findWithRelationsById(requestId)
                        .orElseThrow(
                                () -> new ApiException(HttpStatus.NOT_FOUND, "Request not found"));
        accessPolicy.checkCanView(currentUser, request);

        Attachment attachment =
                attachmentRepository
                        .findById(attachmentId)
                        .orElseThrow(
                                () ->
                                        new ApiException(
                                                HttpStatus.NOT_FOUND, "Attachment not found"));

        if (attachment.getRequest() == null || !requestId.equals(attachment.getRequest().getId())) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Attachment not found");
        }

        String contentType = attachment.getFileType();
        if (contentType == null || !ALLOWED_CONTENT_TYPES.contains(contentType)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Unsupported file type");
        }

        Path filePath =
                resolveStoredPath(attachment.getUrl())
                        .orElseThrow(
                                () ->
                                        new ApiException(
                                                HttpStatus.NOT_FOUND, "Attachment file not found"));
        if (!Files.isRegularFile(filePath) || !Files.isReadable(filePath)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Attachment file not found");
        }

        long contentLength;
        try {
            contentLength = Files.size(filePath);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read attachment file metadata", ex);
        }

        String safeFileName =
                sanitizeFileName(
                        attachment.getFileName(), EXTENSION_BY_MIME.getOrDefault(contentType, ""));
        return new DownloadedAttachment(
                new FileSystemResource(filePath), safeFileName, contentType, contentLength);
    }

    public void deleteFilesForRequest(UUID requestId) {
        List<Attachment> attachments =
                attachmentRepository.findAllByRequestIdOrderByCreatedAtAsc(requestId);
        deleteStoredFiles(attachments);
    }

    public void deleteStoredFiles(List<Attachment> attachments) {
        if (attachments == null || attachments.isEmpty()) {
            return;
        }
        List<Path> paths = new ArrayList<>();
        for (Attachment attachment : attachments) {
            if (attachment != null) {
                resolveStoredPath(attachment.getUrl()).ifPresent(paths::add);
            }
        }
        if (paths.isEmpty()) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            for (Path path : paths) {
                                deleteQuietly(path);
                            }
                        }
                    });
        } else {
            for (Path path : paths) {
                deleteQuietly(path);
            }
        }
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

        if (currentUser.role() == Role.CLIENT) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Access denied");
        }

        return auditLogRepository.findAllByRequestIdOrderByCreatedAtDesc(requestId).stream()
                .map(AuditLogDto::from)
                .toList();
    }

    private long validateAndStoreFile(MultipartFile file, String normalizedMime, Path target) {
        boolean fileCreated = false;
        try (InputStream inputStream = file.getInputStream()) {
            byte[] header = new byte[MAGIC_HEADER_LENGTH];
            int headerLen = readUpTo(inputStream, header);
            if (headerLen == 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "File is empty");
            }
            if (!matchesMagicBytes(header, headerLen, normalizedMime)) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST, "File content does not match declared file type");
            }

            Files.createDirectories(uploadDir);
            long totalWritten = 0;
            try (OutputStream outputStream =
                    Files.newOutputStream(
                            target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                fileCreated = true;
                outputStream.write(header, 0, headerLen);
                totalWritten += headerLen;

                byte[] buffer = new byte[IO_BUFFER_SIZE];
                int read;
                while ((read = inputStream.read(buffer)) != -1) {
                    totalWritten += read;
                    if (totalWritten > MAX_FILE_SIZE_BYTES) {
                        throw new ApiException(
                                HttpStatus.PAYLOAD_TOO_LARGE,
                                "File size exceeds maximum limit of 10MB");
                    }
                    outputStream.write(buffer, 0, read);
                }
            }
            return totalWritten;
        } catch (ApiException ex) {
            if (fileCreated) {
                deleteQuietly(target);
            }
            throw ex;
        } catch (IOException ex) {
            if (fileCreated) {
                deleteQuietly(target);
            }
            throw new IllegalStateException("Failed to store uploaded file", ex);
        }
    }

    private static int readUpTo(InputStream inputStream, byte[] buffer) throws IOException {
        int totalRead = 0;
        while (totalRead < buffer.length) {
            int read = inputStream.read(buffer, totalRead, buffer.length - totalRead);
            if (read == -1) {
                break;
            }
            totalRead += read;
        }
        return totalRead;
    }

    static boolean matchesMagicBytes(byte[] header, int len, String normalizedMime) {
        return switch (normalizedMime) {
            case "image/jpeg" ->
                    len >= 3
                            && header[0] == (byte) 0xFF
                            && header[1] == (byte) 0xD8
                            && header[2] == (byte) 0xFF;
            case "image/png" ->
                    len >= 8
                            && header[0] == (byte) 0x89
                            && header[1] == 0x50
                            && header[2] == 0x4E
                            && header[3] == 0x47
                            && header[4] == 0x0D
                            && header[5] == 0x0A
                            && header[6] == 0x1A
                            && header[7] == 0x0A;
            case "image/webp" ->
                    len >= 12
                            && header[0] == 'R'
                            && header[1] == 'I'
                            && header[2] == 'F'
                            && header[3] == 'F'
                            && header[8] == 'W'
                            && header[9] == 'E'
                            && header[10] == 'B'
                            && header[11] == 'P';
            case "application/pdf" ->
                    len >= 5
                            && header[0] == '%'
                            && header[1] == 'P'
                            && header[2] == 'D'
                            && header[3] == 'F'
                            && header[4] == '-';
            default -> false;
        };
    }

    static String sanitizeFileName(String originalFilename, String requiredExtension) {
        String ext = requiredExtension != null ? requiredExtension.toLowerCase(Locale.ROOT) : "";
        String fallback = "attachment" + ext;
        if (originalFilename == null || originalFilename.isBlank()) {
            return fallback;
        }

        int lastSlash =
                Math.max(originalFilename.lastIndexOf('/'), originalFilename.lastIndexOf('\\'));
        String baseName =
                lastSlash >= 0 ? originalFilename.substring(lastSlash + 1) : originalFilename;

        StringBuilder cleaned = new StringBuilder(baseName.length());
        for (int i = 0; i < baseName.length(); i++) {
            char ch = baseName.charAt(i);
            if (ch >= 0x20 && ch != 0x7F && ch != '"') {
                cleaned.append(ch);
            }
        }
        String result = cleaned.toString().trim();
        if (result.isEmpty() || ".".equals(result) || "..".equals(result)) {
            return fallback;
        }

        // S8: Strip attacker-supplied extension(s) and normalize remaining dots in the stem so
        // polyglot/double extensions like `.html`, `.svg`, `.pdf.html`, `.html.pdf` can never
        // survive. The final extension is ALWAYS forced strictly from EXTENSION_BY_MIME.
        String stem = result;
        int lastDot = stem.lastIndexOf('.');
        if (lastDot > 0) {
            stem = stem.substring(0, lastDot);
        }
        stem = stem.replace('.', '_').trim();
        while (stem.startsWith("_")) {
            stem = stem.substring(1);
        }
        while (stem.endsWith("_")) {
            stem = stem.substring(0, stem.length() - 1);
        }
        if (stem.isEmpty()) {
            return fallback;
        }

        int maxStemLength = Math.max(1, MAX_FILENAME_LENGTH - ext.length());
        if (stem.length() > maxStemLength) {
            stem = stem.substring(0, maxStemLength);
        }
        return stem + ext;
    }

    private Optional<Path> resolveStoredPath(String storedUrl) {
        if (storedUrl == null || storedUrl.isBlank()) {
            return Optional.empty();
        }
        String relativeName =
                storedUrl.startsWith(UPLOAD_URL_PREFIX)
                        ? storedUrl.substring(UPLOAD_URL_PREFIX.length())
                        : storedUrl;
        if (relativeName.isBlank()
                || relativeName.contains("/")
                || relativeName.contains("\\")
                || relativeName.contains("..")) {
            return Optional.empty();
        }
        Path candidate = uploadDir.resolve(relativeName).normalize();
        if (!candidate.startsWith(uploadDir)) {
            return Optional.empty();
        }
        return Optional.of(candidate);
    }

    private void registerRollbackCleanup(Path target) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCompletion(int status) {
                            if (status != STATUS_COMMITTED) {
                                deleteQuietly(target);
                            }
                        }
                    });
        }
    }

    private void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ex) {
            LOG.warn("Failed to delete stored attachment file {}", path, ex);
        }
    }
}
