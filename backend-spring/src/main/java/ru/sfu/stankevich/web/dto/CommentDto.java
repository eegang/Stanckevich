package ru.sfu.stankevich.web.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import ru.sfu.stankevich.domain.Comment;
import ru.sfu.stankevich.domain.enums.Role;

import java.time.Instant;
import java.util.UUID;

public record CommentDto(
        UUID id,
        UUID requestId,
        CommentAuthorDto author,
        String body,
        @JsonProperty("is_internal") boolean isInternal,
        Instant createdAt
) {
    public record CommentAuthorDto(UUID id, String fullName, Role role) {
    }

    public static CommentDto from(Comment c) {
        return new CommentDto(
                c.getId(),
                c.getRequest().getId(),
                new CommentAuthorDto(
                        c.getAuthor().getId(),
                        c.getAuthor().getFullName(),
                        c.getAuthor().getRole()
                ),
                c.getBody(),
                c.isInternal(),
                c.getCreatedAt()
        );
    }
}
