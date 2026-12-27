package ru.sfu.stankevich.service;

import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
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

@Service
public class CommentService {

    private final CommentRepository commentRepository;
    private final RepairRequestRepository requestRepository;
    private final UserRepository userRepository;
    private final AccessPolicy accessPolicy;
    private final AuditService auditService;
    private final NotificationService notificationService;

    public CommentService(
            CommentRepository commentRepository,
            RepairRequestRepository requestRepository,
            UserRepository userRepository,
            AccessPolicy accessPolicy,
            AuditService auditService,
            NotificationService notificationService) {
        this.commentRepository = commentRepository;
        this.requestRepository = requestRepository;
        this.userRepository = userRepository;
        this.accessPolicy = accessPolicy;
        this.auditService = auditService;
        this.notificationService = notificationService;
    }

    @Transactional(readOnly = true)
    public List<CommentDto> listForRequest(UUID requestId, UserPrincipal currentUser) {
        RepairRequest request =
                requestRepository
                        .findWithRelationsById(requestId)
                        .orElseThrow(
                                () -> new ApiException(HttpStatus.NOT_FOUND, "Request not found"));
        accessPolicy.checkCanViewOrNotFound(currentUser, request);

        List<Comment> comments =
                currentUser.role() == Role.CLIENT
                        ? commentRepository.findAllByRequestIdAndInternalFalseOrderByCreatedAtAsc(
                                requestId)
                        : commentRepository.findAllByRequestIdOrderByCreatedAtAsc(requestId);

        return comments.stream().map(CommentDto::from).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public CommentDto create(
            UUID requestId, CreateCommentPayload payload, UserPrincipal currentUser) {
        RepairRequest request =
                requestRepository
                        .findWithRelationsById(requestId)
                        .orElseThrow(
                                () -> new ApiException(HttpStatus.NOT_FOUND, "Request not found"));
        accessPolicy.checkCanViewOrNotFound(currentUser, request);

        if (request.getStatus() == RequestStatus.DONE) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST, "Cannot add comments to a completed request");
        }

        if (payload.requestId() != null && !payload.requestId().equals(requestId)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Request ID mismatch");
        }

        User author =
                userRepository
                        .findById(currentUser.id())
                        .orElseThrow(
                                () ->
                                        new ApiException(
                                                HttpStatus.UNAUTHORIZED,
                                                "User not found or inactive"));

        boolean internal = payload.isInternal() && currentUser.role() != Role.CLIENT;

        Comment comment = new Comment();
        comment.setRequest(request);
        comment.setAuthor(author);
        comment.setBody(payload.body().trim());
        comment.setInternal(internal);

        Comment saved = commentRepository.save(comment);
        auditService.log(request, author, "comment_added", null, null, null, null, null);
        notificationService.notifyCommentParticipants(request, author, internal);

        return CommentDto.from(saved);
    }
}
