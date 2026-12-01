package ru.sfu.stankevich.web;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ru.sfu.stankevich.security.UserPrincipal;
import ru.sfu.stankevich.service.CommentService;
import ru.sfu.stankevich.web.dto.CommentDto;
import ru.sfu.stankevich.web.dto.CreateCommentPayload;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/requests/{requestId}/comments")
public class CommentController {

    private final CommentService commentService;

    public CommentController(CommentService commentService) {
        this.commentService = commentService;
    }

    @GetMapping
    public List<CommentDto> list(
            @PathVariable UUID requestId,
            @AuthenticationPrincipal UserPrincipal currentUser
    ) {
        return commentService.listForRequest(requestId, currentUser);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CommentDto create(
            @PathVariable UUID requestId,
            @Valid @RequestBody CreateCommentPayload payload,
            @AuthenticationPrincipal UserPrincipal currentUser
    ) {
        return commentService.create(requestId, payload, currentUser);
    }
}
