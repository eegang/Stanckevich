package ru.sfu.stankevich.web.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

import java.util.UUID;

public record CreateCommentPayload(
        UUID requestId,
        @NotBlank(message = "Comment body is required")
        String body,
        @JsonProperty("is_internal") boolean isInternal
) {
}
