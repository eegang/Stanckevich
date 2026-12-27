package ru.sfu.stankevich.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ReplaceRequestPayload(
        @NotBlank(message = "Contact person is required")
                @Size(max = 150, message = "Contact person is too long")
                String contactPerson,
        @NotBlank(message = "Description is required")
                @Size(max = 5000, message = "Description is too long")
                String description,
        @Size(max = 5000, message = "Internal notes are too long") String internalNotes,
        @NotNull(message = "Version is required") Long version) {

    public ReplaceRequestPayload(String contactPerson, String description, String internalNotes) {
        this(contactPerson, description, internalNotes, null);
    }
}
