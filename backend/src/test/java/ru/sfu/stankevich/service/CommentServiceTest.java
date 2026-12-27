package ru.sfu.stankevich.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import ru.sfu.stankevich.domain.Comment;
import ru.sfu.stankevich.domain.RepairRequest;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.enums.RequestStatus;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.error.ApiException;
import ru.sfu.stankevich.repository.CommentRepository;
import ru.sfu.stankevich.repository.RepairRequestRepository;
import ru.sfu.stankevich.repository.UserRepository;
import ru.sfu.stankevich.security.UserPrincipal;
import ru.sfu.stankevich.web.dto.CommentDto;
import ru.sfu.stankevich.web.dto.CreateCommentPayload;

@ExtendWith(MockitoExtension.class)
class CommentServiceTest {

    @Mock private CommentRepository commentRepository;
    @Mock private RepairRequestRepository requestRepository;
    @Mock private UserRepository userRepository;
    @Mock private AuditService auditService;
    @Mock private NotificationService notificationService;

    private CommentService commentService;

    @BeforeEach
    void setUp() {
        commentService =
                new CommentService(
                        commentRepository,
                        requestRepository,
                        userRepository,
                        new AccessPolicy(),
                        auditService,
                        notificationService);
    }

    @Test
    void listForRequestHidesInternalCommentsForClientAndShowsAllForTechnician() {
        UUID clientId = UUID.randomUUID();
        UUID techId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, clientId, techId);

        Comment publicComment = buildComment(request, request.getClient(), "Публичный", false);
        Comment internalComment =
                buildComment(request, request.getAssignedTo(), "Внутренний", true);

        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(request));
        when(commentRepository.findAllByRequestIdAndInternalFalseOrderByCreatedAtAsc(reqId))
                .thenReturn(List.of(publicComment));
        when(commentRepository.findAllByRequestIdOrderByCreatedAtAsc(reqId))
                .thenReturn(List.of(publicComment, internalComment));

        List<CommentDto> clientComments =
                commentService.listForRequest(
                        reqId,
                        new UserPrincipal(clientId, "c@test.com", "Client", Role.CLIENT, true));
        assertThat(clientComments).hasSize(1);
        assertThat(clientComments.get(0).body()).isEqualTo("Публичный");

        List<CommentDto> techComments =
                commentService.listForRequest(
                        reqId,
                        new UserPrincipal(techId, "t@test.com", "Tech", Role.TECHNICIAN, true));
        assertThat(techComments).hasSize(2);
    }

    @Test
    void createForcesPublicFlagForClientEvenWhenPayloadRequestsInternal() {
        UUID clientId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, clientId, null);

        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(request));
        when(userRepository.findById(clientId)).thenReturn(Optional.of(request.getClient()));
        when(commentRepository.save(any(Comment.class))).thenAnswer(inv -> inv.getArgument(0));

        CommentDto created =
                commentService.create(
                        reqId,
                        new CreateCommentPayload(reqId, "  Проверили питание  ", true),
                        new UserPrincipal(clientId, "c@test.com", "Client", Role.CLIENT, true));

        assertThat(created.isInternal()).isFalse();
        assertThat(created.body()).isEqualTo("Проверили питание");
        verify(auditService)
                .log(
                        eq(request),
                        eq(request.getClient()),
                        eq("comment_added"),
                        any(),
                        any(),
                        any(),
                        any(),
                        any());
        verify(notificationService).notifyCommentParticipants(request, request.getClient(), false);
    }

    @Test
    void createRejectsMismatchedRequestId() {
        UUID clientId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, clientId, null);
        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(request));

        assertThatThrownBy(
                        () ->
                                commentService.create(
                                        reqId,
                                        new CreateCommentPayload(UUID.randomUUID(), "Текст", false),
                                        new UserPrincipal(
                                                clientId,
                                                "c@test.com",
                                                "Client",
                                                Role.CLIENT,
                                                true)))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                            assertThat(apiEx.getDetail()).isEqualTo("Request ID mismatch");
                        });
    }

    @Test
    void createRejectsCompletedRequest() {
        UUID clientId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, clientId, null);
        request.setStatus(RequestStatus.DONE);
        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(request));

        assertThatThrownBy(
                        () ->
                                commentService.create(
                                        reqId,
                                        new CreateCommentPayload(reqId, "Комментарий", false),
                                        new UserPrincipal(
                                                clientId,
                                                "c@test.com",
                                                "Client",
                                                Role.CLIENT,
                                                true)))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                            assertThat(apiEx.getDetail())
                                    .isEqualTo("Cannot add comments to a completed request");
                        });
    }

    @Test
    void listAndCreateReturn404ForForeignClient() {
        UUID ownerId = UUID.randomUUID();
        UUID foreignId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        RepairRequest request = buildRequest(reqId, ownerId, null);
        when(requestRepository.findWithRelationsById(reqId)).thenReturn(Optional.of(request));
        UserPrincipal foreign =
                new UserPrincipal(foreignId, "other@test.com", "Other", Role.CLIENT, true);

        assertThatThrownBy(() -> commentService.listForRequest(reqId, foreign))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.NOT_FOUND));

        assertThatThrownBy(
                        () ->
                                commentService.create(
                                        reqId,
                                        new CreateCommentPayload(reqId, "Текст", false),
                                        foreign))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.NOT_FOUND));
    }

    private RepairRequest buildRequest(UUID reqId, UUID clientId, UUID techId) {
        User client = new User();
        client.setId(clientId);
        client.setFullName("Клиент");
        client.setRole(Role.CLIENT);

        RepairRequest req = new RepairRequest();
        req.setId(reqId);
        req.setClient(client);

        if (techId != null) {
            User tech = new User();
            tech.setId(techId);
            tech.setFullName("Техник");
            tech.setRole(Role.TECHNICIAN);
            req.setAssignedTo(tech);
        }
        return req;
    }

    private Comment buildComment(RepairRequest req, User author, String body, boolean internal) {
        Comment comment = new Comment();
        comment.setId(UUID.randomUUID());
        comment.setRequest(req);
        comment.setAuthor(author);
        comment.setBody(body);
        comment.setInternal(internal);
        return comment;
    }
}
