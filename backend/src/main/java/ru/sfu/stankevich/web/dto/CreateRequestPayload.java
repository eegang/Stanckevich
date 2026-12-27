package ru.sfu.stankevich.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateRequestPayload(
        @NotBlank(message = "Machine name is required")
                @Size(max = 150, message = "Machine name is too long")
                String machineName,
        @NotBlank(message = "Machine type is required")
                @Size(max = 100, message = "Machine type is too long")
                String machineType,
        @Size(max = 100, message = "Serial number is too long") String serialNumber,
        @NotBlank(message = "Description is required")
                @Size(max = 5000, message = "Description is too long")
                String description,
        @NotBlank(message = "Contact person is required")
                @Size(max = 150, message = "Contact person is too long")
                String contactPerson) {}
