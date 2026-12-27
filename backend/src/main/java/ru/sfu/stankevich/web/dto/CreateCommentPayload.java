package ru.sfu.stankevich.web.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record CreateCommentPayload(
        UUID requestId,
        @NotBlank(message = "Comment body is required")
                @Size(max = 5000, message = "Comment body is too long")
                String body,
        @JsonProperty("is_internal") boolean isInternal) {}
