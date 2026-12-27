package ru.sfu.stankevich.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeAll;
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

    private static byte[] validPng;
    private static byte[] validJpeg;
    private static byte[] validWebp;
    private static final byte[] VALID_PDF =
            "%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);

    @TempDir Path tempDir;

    @Mock private AttachmentRepository attachmentRepository;
    @Mock private AuditLogRepository auditLogRepository;
    @Mock private RepairRequestRepository requestRepository;
    @Mock private UserRepository userRepository;
    @Mock private AuditService auditService;

    private AttachmentService attachmentService;

    @BeforeAll
    static void initSampleImages() throws Exception {
        BufferedImage img = new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB);
        img.setRGB(0, 0, Color.RED.getRGB());
        ByteArrayOutputStream pngOut = new ByteArrayOutputStream();
        ImageIO.write(img, "png", pngOut);
        validPng = pngOut.toByteArray();

        ByteArrayOutputStream jpgOut = new ByteArrayOutputStream();
        ImageIO.write(img, "jpg", jpgOut);
        validJpeg = jpgOut.toByteArray();

        ByteBuffer buf = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN);
        buf.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(12); // fileSize - 8 = 20 - 8
        buf.put("WEBP".getBytes(StandardCharsets.US_ASCII));
        buf.put("VP8 ".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(0);
        validWebp = buf.array();
    }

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
                        auditService,
                        null);
    }

    @Test
    void uploadValidImageReencodesAndStripsMimeParams() throws Exception {
        UUID clientId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, clientId);
        User actor = request.getClient();

        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(request));
        when(requestRepository.findByIdForUpdate(reqId)).thenReturn(Optional.of(request));
        when(userRepository.getReferenceById(clientId)).thenReturn(actor);
        when(attachmentRepository.save(any(Attachment.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        // Include MIME parameter "; charset=binary" (H-2)
        MockMultipartFile file =
                new MockMultipartFile("file", "photo.PNG", "IMAGE/PNG; charset=binary", validPng);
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
    void uploadSupportsJpegWebpAndPdfWithValidStructures() throws Exception {
        UUID clientId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, clientId);
        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(request));
        when(requestRepository.findByIdForUpdate(reqId)).thenReturn(Optional.of(request));
        when(userRepository.getReferenceById(clientId)).thenReturn(request.getClient());
        when(attachmentRepository.save(any(Attachment.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        UserPrincipal principal =
                new UserPrincipal(clientId, "c@test.com", "Client", Role.CLIENT, true);

        AttachmentDto jpgDto =
                attachmentService.upload(
                        reqId,
                        new MockMultipartFile("file", "photo.jpeg", "image/jpeg", validJpeg),
                        principal);
        AttachmentDto webpDto =
                attachmentService.upload(
                        reqId,
                        new MockMultipartFile("file", "photo.webp", "image/webp", validWebp),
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
    void uploadRejectsActiveContentPdfTruncatedPdfAndPolyglotImages() throws Exception {
        UUID clientId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, clientId);
        UserPrincipal principal =
                new UserPrincipal(clientId, "c@test.com", "Client", Role.CLIENT, true);
        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(request));

        // PDF with /JavaScript active content
        MockMultipartFile jsPdf =
                new MockMultipartFile(
                        "file",
                        "evil.pdf",
                        "application/pdf",
                        "%PDF-1.7\n/OpenAction << /S /JavaScript /JS (app.alert(1)) >>\n%%EOF\n"
                                .getBytes(StandardCharsets.US_ASCII));
        assertThatThrownBy(() -> attachmentService.upload(reqId, jsPdf, principal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                            assertThat(apiEx.getDetail()).contains("active content");
                        });

        // Truncated PDF missing %%EOF
        MockMultipartFile truncatedPdf =
                new MockMultipartFile(
                        "file",
                        "trunc.pdf",
                        "application/pdf",
                        "%PDF-1.7\n<html><script>alert(1)</script></html>"
                                .getBytes(StandardCharsets.US_ASCII));
        assertThatThrownBy(() -> attachmentService.upload(reqId, truncatedPdf, principal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));

        // Spoofed PNG magic header with garbage body fails ImageIO decode
        MockMultipartFile corruptPng =
                new MockMultipartFile(
                        "file",
                        "bad.png",
                        "image/png",
                        new byte[] {
                            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01, 0x02
                        });
        assertThatThrownBy(() -> attachmentService.upload(reqId, corruptPng, principal))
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
        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(request));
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
        assertThat(AttachmentService.sanitizeFileName("  ", ".pdf")).isEqualTo("attachment.pdf");
    }

    @Test
    void uploadRejectsEmptyOversizedAndUnsupportedFiles() throws Exception {
        UUID clientId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, clientId);
        UserPrincipal principal =
                new UserPrincipal(clientId, "c@test.com", "Client", Role.CLIENT, true);

        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(request));

        MockMultipartFile emptyFile =
                new MockMultipartFile("file", "empty.png", "image/png", new byte[0]);
        assertThatThrownBy(() -> attachmentService.upload(reqId, emptyFile, principal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));

        byte[] oversized = new byte[(int) AttachmentService.MAX_FILE_SIZE_BYTES + 1];
        System.arraycopy(validPng, 0, oversized, 0, validPng.length);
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
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void uploadDeletesStoredFileOnDatabaseErrorAndRollback() throws Exception {
        UUID clientId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, clientId);
        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(request));
        when(requestRepository.findByIdForUpdate(reqId)).thenReturn(Optional.of(request));
        when(attachmentRepository.save(any(Attachment.class)))
                .thenThrow(new IllegalStateException("DB failure"));

        MockMultipartFile png = new MockMultipartFile("file", "photo.png", "image/png", validPng);
        UserPrincipal principal =
                new UserPrincipal(clientId, "c@test.com", "Client", Role.CLIENT, true);

        assertThatThrownBy(() -> attachmentService.upload(reqId, png, principal))
                .isInstanceOf(IllegalStateException.class);
        try (Stream<Path> files = Files.list(tempDir)) {
            assertThat(files.count()).isZero();
        }

        // Now verify rollback cleanup
        when(userRepository.getReferenceById(clientId)).thenReturn(request.getClient());
        when(attachmentRepository.save(any(Attachment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        TransactionSynchronizationManager.initSynchronization();
        try {
            attachmentService.upload(reqId, png, principal);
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
    void loadAttachmentFileReturns404ForForeignClientAndRejectsSymlinks() throws Exception {
        UUID ownerId = UUID.randomUUID();
        UUID foreignId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        UUID attachmentId = UUID.randomUUID();
        UUID symlinkId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, ownerId);

        String storedName = UUID.randomUUID() + ".png";
        Path storedFile = tempDir.resolve(storedName);
        Files.write(storedFile, validPng);

        Attachment attachment = new Attachment();
        attachment.setId(attachmentId);
        attachment.setRequest(request);
        attachment.setFileName("defect.html");
        attachment.setFileType("image/png");
        attachment.setFileSize(validPng.length);
        attachment.setUrl("/uploads/" + storedName);

        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(request));
        when(attachmentRepository.findById(attachmentId)).thenReturn(Optional.of(attachment));

        UserPrincipal owner = new UserPrincipal(ownerId, "c@test.com", "Owner", Role.CLIENT, true);
        UserPrincipal foreign =
                new UserPrincipal(foreignId, "x@test.com", "Other", Role.CLIENT, true);

        AttachmentService.DownloadedAttachment downloaded =
                attachmentService.loadAttachmentFile(reqId, attachmentId, owner);
        assertThat(downloaded.fileName()).isEqualTo("defect.png");

        // M-1: Foreign client gets 404 (no UUID oracle)
        assertThatThrownBy(() -> attachmentService.loadAttachmentFile(reqId, attachmentId, foreign))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.NOT_FOUND));

        // H-2: Symlink inside uploads dir is rejected
        Path linkPath = tempDir.resolve(UUID.randomUUID() + ".png");
        Files.createSymbolicLink(linkPath, storedFile);
        Attachment symAttachment = new Attachment();
        symAttachment.setId(symlinkId);
        symAttachment.setRequest(request);
        symAttachment.setFileName("sym.png");
        symAttachment.setFileType("image/png");
        symAttachment.setFileSize(validPng.length);
        symAttachment.setUrl("/uploads/" + linkPath.getFileName());
        when(attachmentRepository.findById(symlinkId)).thenReturn(Optional.of(symAttachment));

        assertThatThrownBy(() -> attachmentService.loadAttachmentFile(reqId, symlinkId, owner))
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
        Files.write(path1, validPng);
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
    void listAttachmentsAndAuditLogsEnforceNotFoundForForeignClient() {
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
                                        .isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void uploadRejectsCompletedRequestAndExcessAttachments() throws Exception {
        UUID clientId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        RepairRequest doneRequest = buildRequest(reqId, clientId);
        doneRequest.setStatus(RequestStatus.DONE);
        UserPrincipal principal =
                new UserPrincipal(clientId, "c@test.com", "Client", Role.CLIENT, true);

        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(doneRequest));

        MockMultipartFile png = new MockMultipartFile("file", "photo.png", "image/png", validPng);
        assertThatThrownBy(() -> attachmentService.upload(reqId, png, principal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));

        RepairRequest activeRequest = buildRequest(reqId, clientId);
        activeRequest.setStatus(RequestStatus.IN_PROGRESS);
        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(activeRequest));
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
