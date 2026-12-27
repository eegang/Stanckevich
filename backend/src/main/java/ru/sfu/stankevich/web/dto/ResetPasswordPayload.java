package ru.sfu.stankevich.web.dto;

import jakarta.validation.constraints.NotBlank;
import ru.sfu.stankevich.validation.StrongPassword;

public record ResetPasswordPayload(
        @NotBlank(message = "New password is required") @StrongPassword String newPassword) {}
