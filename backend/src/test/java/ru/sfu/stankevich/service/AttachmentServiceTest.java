package ru.sfu.stankevich.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import ru.sfu.stankevich.config.AppProperties;
import ru.sfu.stankevich.domain.Attachment;
import ru.sfu.stankevich.domain.RepairRequest;
import ru.sfu.stankevich.domain.User;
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

        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(request));
        when(userRepository.getReferenceById(clientId)).thenReturn(actor);
        when(attachmentRepository.save(any(Attachment.class)))
                .thenAnswer(
                        inv -> {
                            Attachment a = inv.getArgument(0);
                            a.setId(UUID.randomUUID());
                            return a;
                        });

        MockMultipartFile file =
                new MockMultipartFile("file", "photo.PNG", "IMAGE/PNG", new byte[] {1, 2, 3, 4});
        UserPrincipal principal =
                new UserPrincipal(clientId, "c@test.com", "Client", Role.CLIENT, true);

        AttachmentDto dto = attachmentService.upload(reqId, file, principal);

        assertThat(dto.fileName()).isEqualTo("photo.PNG");
        assertThat(dto.fileType()).isEqualTo("image/png");
        assertThat(dto.url()).startsWith("/uploads/").endsWith(".png");
        assertThat(Files.list(tempDir).count()).isEqualTo(1);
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
    void uploadRejectsEmptyFileAndUnsupportedMimeType() {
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
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                            assertThat(apiEx.getDetail()).isEqualTo("File is empty");
                        });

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
    }

    @Test
    void uploadFallsBackToSafeMimeExtensionWhenFilenameHasNoExtension() {
        UUID clientId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, clientId);
        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(request));
        when(userRepository.getReferenceById(clientId)).thenReturn(request.getClient());
        when(attachmentRepository.save(any(Attachment.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        MockMultipartFile pdfWithoutExt =
                new MockMultipartFile(
                        "file", "manual", "application/pdf", new byte[] {37, 80, 68, 70});
        UserPrincipal principal =
                new UserPrincipal(clientId, "c@test.com", "Client", Role.CLIENT, true);

        AttachmentDto dto = attachmentService.upload(reqId, pdfWithoutExt, principal);

        assertThat(dto.url()).startsWith("/uploads/").endsWith(".pdf");
    }

    @Test
    void listAttachmentsAndAuditLogsEnforceAccessPolicy() {
        UUID ownerId = UUID.randomUUID();
        UUID foreignId = UUID.randomUUID();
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

        assertThat(attachmentService.listAttachments(reqId, owner)).isEmpty();
        assertThat(attachmentService.listAuditLogs(reqId, owner)).isEmpty();
        assertThatThrownBy(() -> attachmentService.listAttachments(reqId, foreign))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));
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
