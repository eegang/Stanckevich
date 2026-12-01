package ru.sfu.stankevich.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ReplaceRequestPayload(
        @NotBlank(message = "Contact person is required")
                @Size(max = 150, message = "Contact person is too long")
                String contactPerson,
        @NotBlank(message = "Description is required") String description,
        String internalNotes) {}
