package ru.sfu.stankevich.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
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

@ExtendWith(MockitoExtension.class)
class AttachmentServiceTest {

    private static final byte[] VALID_PNG =
            new byte[] {
                (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D
            };
    private static final byte[] VALID_JPEG =
            new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10};
    private static final byte[] VALID_WEBP =
            new byte[] {'R', 'I', 'F', 'F', 0x24, 0x00, 0x00, 0x00, 'W', 'E', 'B', 'P', 0x56};
    private static final byte[] VALID_PDF = "%PDF-1.4\n%test\n".getBytes(StandardCharsets.US_ASCII);

    @TempDir Path tempDir;

    @Mock private AttachmentRepository attachmentRepository;
    @Mock private AuditLogRepository auditLogRepository;
    @Mock private RepairRequestRepository requestRepository;
    @Mock private UserRepository userRepository;
    @Mock private AuditService auditService;

    private AttachmentService attachmentService;

    @BeforeEach
    void setUp() {
        AppProperties properties = new AppProperties();
        properties.getStorage().setUploadDir(tempDir.toString());
        attachmentService =
                new AttachmentService(
                        properties,
                        attachmentRepository,
                        auditLogRepository,
                        requestRepository,
                        userRepository,
                        new AccessPolicy(),
                        auditService);
    }

    @Test
    void uploadValidImageStoresFileAndCreatesAuditLog() throws Exception {
        UUID clientId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, clientId);
        User actor = request.getClient();

        when(requestRepository.findByIdForUpdate(reqId)).thenReturn(Optional.of(request));
        when(userRepository.getReferenceById(clientId)).thenReturn(actor);
        when(attachmentRepository.save(any(Attachment.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        MockMultipartFile file = new MockMultipartFile("file", "photo.PNG", "IMAGE/PNG", VALID_PNG);
        UserPrincipal principal =
                new UserPrincipal(clientId, "c@test.com", "Client", Role.CLIENT, true);

        AttachmentDto dto = attachmentService.upload(reqId, file, principal);

        assertThat(dto.fileName()).isEqualTo("photo.png");
        assertThat(dto.fileType()).isEqualTo("image/png");
        assertThat(dto.url())
                .isEqualTo("/requests/" + reqId + "/attachments/" + dto.id() + "/download");
        try (Stream<Path> files = Files.list(tempDir)) {
            List<Path> stored = files.toList();
            assertThat(stored).hasSize(1);
            assertThat(stored.getFirst().getFileName().toString()).endsWith(".png");
        }
        verify(auditService)
                .log(
                        eq(request),
                        eq(actor),
                        eq("attachment_uploaded"),
                        any(),
                        any(),
                        any(),
                        any(),
                        any());
    }

    @Test
    void uploadSupportsJpegWebpAndPdfWithMatchingMagicBytes() throws Exception {
        UUID clientId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, clientId);
        when(requestRepository.findByIdForUpdate(reqId)).thenReturn(Optional.of(request));
        when(userRepository.getReferenceById(clientId)).thenReturn(request.getClient());
        when(attachmentRepository.save(any(Attachment.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        UserPrincipal principal =
                new UserPrincipal(clientId, "c@test.com", "Client", Role.CLIENT, true);

        AttachmentDto jpgDto =
                attachmentService.upload(
                        reqId,
                        new MockMultipartFile("file", "photo.jpeg", "image/jpeg", VALID_JPEG),
                        principal);
        AttachmentDto webpDto =
                attachmentService.upload(
                        reqId,
                        new MockMultipartFile("file", "photo.webp", "image/webp", VALID_WEBP),
                        principal);
        AttachmentDto pdfDto =
                attachmentService.upload(
                        reqId,
                        new MockMultipartFile("file", "manual", "application/pdf", VALID_PDF),
                        principal);

        assertThat(jpgDto.fileName()).isEqualTo("photo.jpg");
        assertThat(webpDto.fileName()).isEqualTo("photo.webp");
        assertThat(pdfDto.fileName()).isEqualTo("manual.pdf");

        try (Stream<Path> files = Files.list(tempDir)) {
            List<String> extensions =
                    files.map(p -> p.getFileName().toString())
                            .map(name -> name.substring(name.lastIndexOf('.')))
                            .toList();
            assertThat(extensions).containsExactlyInAnyOrder(".jpg", ".webp", ".pdf");
        }
    }

    @Test
    void uploadRejectsSpoofedHtmlAndMismatchedMagicBytes() throws Exception {
        UUID clientId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, clientId);
        UserPrincipal principal =
                new UserPrincipal(clientId, "c@test.com", "Client", Role.CLIENT, true);
        when(requestRepository.findByIdForUpdate(reqId)).thenReturn(Optional.of(request));

        MockMultipartFile spoofedHtml =
                new MockMultipartFile(
                        "file",
                        "evil.html",
                        "image/png",
                        "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> attachmentService.upload(reqId, spoofedHtml, principal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                            assertThat(apiEx.getDetail())
                                    .isEqualTo("File content does not match declared file type");
                        });

        MockMultipartFile pngAsPdf =
                new MockMultipartFile("file", "fake.pdf", "application/pdf", VALID_PNG);
        assertThatThrownBy(() -> attachmentService.upload(reqId, pngAsPdf, principal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));

        try (Stream<Path> files = Files.list(tempDir)) {
            assertThat(files.count()).isZero();
        }
    }

    @Test
    void uploadForcesSafeMimeExtensionInBothDiskNameAndDisplayName() throws Exception {
        UUID clientId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, clientId);
        when(requestRepository.findByIdForUpdate(reqId)).thenReturn(Optional.of(request));
        when(userRepository.getReferenceById(clientId)).thenReturn(request.getClient());
        when(attachmentRepository.save(any(Attachment.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        MockMultipartFile polyglot =
                new MockMultipartFile("file", "акт_осмотра.html", "application/pdf", VALID_PDF);
        UserPrincipal principal =
                new UserPrincipal(clientId, "c@test.com", "Client", Role.CLIENT, true);

        AttachmentDto dto = attachmentService.upload(reqId, polyglot, principal);

        assertThat(dto.fileName()).isEqualTo("акт_осмотра.pdf");
        assertThat(dto.url()).startsWith("/requests/" + reqId + "/attachments/");
        try (Stream<Path> files = Files.list(tempDir)) {
            List<Path> stored = files.toList();
            assertThat(stored).hasSize(1);
            assertThat(stored.getFirst().getFileName().toString())
                    .endsWith(".pdf")
                    .doesNotEndWith(".html");
        }
    }

    @Test
    void sanitizeFileNameForcesMimeExtensionAndStripsDoubleExtensions() {
        String longName = "../../dir/" + "a".repeat(300) + "\r\n\".html";
        String sanitized = AttachmentService.sanitizeFileName(longName, ".png");

        assertThat(sanitized).hasSizeLessThanOrEqualTo(255);
        assertThat(sanitized).endsWith(".png");
        assertThat(sanitized).doesNotContain("/", "\\", "\r", "\n", "\"", ".html");
        assertThat(AttachmentService.sanitizeFileName("evil.pdf.html", ".pdf"))
                .isEqualTo("evil_pdf.pdf");
        assertThat(AttachmentService.sanitizeFileName("evil.html.pdf", ".pdf"))
                .isEqualTo("evil_html.pdf");
        assertThat(AttachmentService.sanitizeFileName("  ", ".pdf")).isEqualTo("attachment.pdf");
    }

    @Test
    void uploadRejectsEmptyOversizedAndUnsupportedFiles() throws Exception {
        UUID clientId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, clientId);
        UserPrincipal principal =
                new UserPrincipal(clientId, "c@test.com", "Client", Role.CLIENT, true);

        when(requestRepository.findByIdForUpdate(reqId)).thenReturn(Optional.of(request));

        MockMultipartFile emptyFile =
                new MockMultipartFile("file", "empty.png", "image/png", new byte[0]);
        assertThatThrownBy(() -> attachmentService.upload(reqId, emptyFile, principal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                            assertThat(apiEx.getDetail()).isEqualTo("File is empty");
                        });

        byte[] oversized = new byte[(int) AttachmentService.MAX_FILE_SIZE_BYTES + 1];
        System.arraycopy(VALID_PNG, 0, oversized, 0, VALID_PNG.length);
        MockMultipartFile hugeFile =
                new MockMultipartFile("file", "huge.png", "image/png", oversized);
        assertThatThrownBy(() -> attachmentService.upload(reqId, hugeFile, principal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE));

        MockMultipartFile textFile =
                new MockMultipartFile("file", "script.sh", "text/plain", "echo hi".getBytes());
        assertThatThrownBy(() -> attachmentService.upload(reqId, textFile, principal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                            assertThat(apiEx.getDetail()).isEqualTo("Unsupported file type");
                        });

        try (Stream<Path> files = Files.list(tempDir)) {
            assertThat(files.count()).isZero();
        }
    }

    @Test
    void uploadDeletesStoredFileWhenDatabaseSaveFails() throws Exception {
        UUID clientId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, clientId);
        when(requestRepository.findByIdForUpdate(reqId)).thenReturn(Optional.of(request));
        when(attachmentRepository.save(any(Attachment.class)))
                .thenThrow(new IllegalStateException("DB failure"));

        MockMultipartFile png = new MockMultipartFile("file", "photo.png", "image/png", VALID_PNG);
        UserPrincipal principal =
                new UserPrincipal(clientId, "c@test.com", "Client", Role.CLIENT, true);

        assertThatThrownBy(() -> attachmentService.upload(reqId, png, principal))
                .isInstanceOf(IllegalStateException.class);

        try (Stream<Path> files = Files.list(tempDir)) {
            assertThat(files.count()).isZero();
        }
    }

    @Test
    void uploadDeletesStoredFileOnTransactionRollback() throws Exception {
        UUID clientId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, clientId);
        when(requestRepository.findByIdForUpdate(reqId)).thenReturn(Optional.of(request));
        when(userRepository.getReferenceById(clientId)).thenReturn(request.getClient());
        when(attachmentRepository.save(any(Attachment.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        TransactionSynchronizationManager.initSynchronization();
        try {
            MockMultipartFile png =
                    new MockMultipartFile("file", "photo.png", "image/png", VALID_PNG);
            UserPrincipal principal =
                    new UserPrincipal(clientId, "c@test.com", "Client", Role.CLIENT, true);

            attachmentService.upload(reqId, png, principal);
            try (Stream<Path> files = Files.list(tempDir)) {
                assertThat(files.count()).isEqualTo(1);
            }

            for (TransactionSynchronization sync :
                    TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        try (Stream<Path> files = Files.list(tempDir)) {
            assertThat(files.count()).isZero();
        }
    }

    @Test
    void loadAttachmentFileEnforcesAccessPolicyAndOwnership() throws Exception {
        UUID ownerId = UUID.randomUUID();
        UUID foreignId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        UUID otherReqId = UUID.randomUUID();
        UUID attachmentId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, ownerId);

        String storedName = UUID.randomUUID() + ".png";
        Path storedFile = tempDir.resolve(storedName);
        Files.write(storedFile, VALID_PNG);

        Attachment attachment = new Attachment();
        attachment.setId(attachmentId);
        attachment.setRequest(request);
        attachment.setFileName("defect.html");
        attachment.setFileType("image/png");
        attachment.setFileSize(VALID_PNG.length);
        attachment.setUrl("/uploads/" + storedName);

        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(request));
        when(attachmentRepository.findById(attachmentId)).thenReturn(Optional.of(attachment));

        UserPrincipal owner = new UserPrincipal(ownerId, "c@test.com", "Owner", Role.CLIENT, true);
        UserPrincipal foreign =
                new UserPrincipal(foreignId, "x@test.com", "Other", Role.CLIENT, true);

        AttachmentService.DownloadedAttachment downloaded =
                attachmentService.loadAttachmentFile(reqId, attachmentId, owner);
        assertThat(downloaded.fileName()).isEqualTo("defect.png");
        assertThat(downloaded.contentType()).isEqualTo("image/png");
        assertThat(downloaded.contentLength()).isEqualTo(VALID_PNG.length);
        assertThat(downloaded.resource().exists()).isTrue();

        assertThatThrownBy(() -> attachmentService.loadAttachmentFile(reqId, attachmentId, foreign))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        RepairRequest otherRequest = buildRequest(otherReqId, ownerId);
        when(requestRepository.findWithRelationsById(otherReqId))
                .thenReturn(Optional.of(otherRequest));
        assertThatThrownBy(
                        () -> attachmentService.loadAttachmentFile(otherReqId, attachmentId, owner))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void deleteFilesForRequestRemovesFilesFromDisk() throws Exception {
        UUID reqId = UUID.randomUUID();
        String file1 = UUID.randomUUID() + ".png";
        String file2 = UUID.randomUUID() + ".pdf";
        Path path1 = tempDir.resolve(file1);
        Path path2 = tempDir.resolve(file2);
        Files.write(path1, VALID_PNG);
        Files.write(path2, VALID_PDF);

        Attachment a1 = new Attachment();
        a1.setUrl("/uploads/" + file1);
        Attachment a2 = new Attachment();
        a2.setUrl("/uploads/" + file2);
        Attachment badTraversal = new Attachment();
        badTraversal.setUrl("/uploads/../outside.txt");

        when(attachmentRepository.findAllByRequestIdOrderByCreatedAtAsc(reqId))
                .thenReturn(List.of(a1, a2, badTraversal));

        attachmentService.deleteFilesForRequest(reqId);

        assertThat(Files.exists(path1)).isFalse();
        assertThat(Files.exists(path2)).isFalse();
    }

    @Test
    void listAttachmentsAndAuditLogsEnforceAccessPolicyAndHideAuditFromClient() {
        UUID ownerId = UUID.randomUUID();
        UUID foreignId = UUID.randomUUID();
        UUID managerId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, ownerId);

        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(request));
        when(attachmentRepository.findAllByRequestIdOrderByCreatedAtAsc(reqId))
                .thenReturn(List.of());
        when(auditLogRepository.findAllByRequestIdOrderByCreatedAtDesc(reqId))
                .thenReturn(List.of());

        UserPrincipal owner = new UserPrincipal(ownerId, "c@test.com", "Owner", Role.CLIENT, true);
        UserPrincipal foreign =
                new UserPrincipal(foreignId, "x@test.com", "Other", Role.CLIENT, true);
        UserPrincipal manager =
                new UserPrincipal(managerId, "m@test.com", "Manager", Role.MANAGER, true);

        assertThat(attachmentService.listAttachments(reqId, owner)).isEmpty();
        assertThat(attachmentService.listAuditLogs(reqId, manager)).isEmpty();

        assertThatThrownBy(() -> attachmentService.listAuditLogs(reqId, owner))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        assertThatThrownBy(() -> attachmentService.listAttachments(reqId, foreign))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void uploadRejectsCompletedRequestAndExcessAttachments() throws Exception {
        UUID clientId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        RepairRequest doneRequest = buildRequest(reqId, clientId);
        doneRequest.setStatus(RequestStatus.DONE);
        UserPrincipal principal =
                new UserPrincipal(clientId, "c@test.com", "Client", Role.CLIENT, true);

        when(requestRepository.findByIdForUpdate(reqId)).thenReturn(Optional.of(doneRequest));

        MockMultipartFile png = new MockMultipartFile("file", "photo.png", "image/png", VALID_PNG);
        assertThatThrownBy(() -> attachmentService.upload(reqId, png, principal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                            assertThat(apiEx.getDetail())
                                    .isEqualTo("Cannot upload attachments to a completed request");
                        });

        RepairRequest activeRequest = buildRequest(reqId, clientId);
        activeRequest.setStatus(RequestStatus.IN_PROGRESS);
        when(requestRepository.findByIdForUpdate(reqId)).thenReturn(Optional.of(activeRequest));
        List<Attachment> tenAttachments =
                IntStream.range(0, AttachmentService.MAX_ATTACHMENTS_PER_REQUEST)
                        .mapToObj(i -> new Attachment())
                        .toList();
        when(attachmentRepository.findAllByRequestIdOrderByCreatedAtAsc(reqId))
                .thenReturn(tenAttachments);

        assertThatThrownBy(() -> attachmentService.upload(reqId, png, principal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                            assertThat(apiEx.getDetail()).contains("Maximum number of attachments");
                        });

        try (Stream<Path> files = Files.list(tempDir)) {
            assertThat(files.count()).isZero();
        }
    }

    private RepairRequest buildRequest(UUID reqId, UUID clientId) {
        User client = new User();
        client.setId(clientId);
        client.setFullName("Клиент");
        client.setRole(Role.CLIENT);

        RepairRequest req = new RepairRequest();
        req.setId(reqId);
        req.setClient(client);
        return req;
    }
}
