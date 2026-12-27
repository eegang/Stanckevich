package ru.sfu.stankevich.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import ru.sfu.stankevich.validation.MaxUtf8Bytes;
import ru.sfu.stankevich.validation.StrongPassword;

public record ChangePasswordRequest(
        @NotBlank(message = "Current password is required")
                @Size(max = 72, message = "Current password is too long")
                @MaxUtf8Bytes(
                        value = 72,
                        message = "Current password must not exceed 72 UTF-8 bytes")
                String currentPassword,
        @NotBlank(message = "New password is required") @StrongPassword String newPassword) {}
