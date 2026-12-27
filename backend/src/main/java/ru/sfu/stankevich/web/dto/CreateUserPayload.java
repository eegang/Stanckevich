package ru.sfu.stankevich.web.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import ru.sfu.stankevich.domain.enums.Role;

public record CreateUserPayload(
        @NotBlank(message = "Email is required")
                @Email(message = "Invalid email format")
                @Size(max = 255, message = "Email is too long")
                String email,
        @NotBlank(message = "Password is required")
                @Size(min = 6, max = 72, message = "Password must be between 6 and 72 characters")
                String password,
        @NotBlank(message = "Full name is required")
                @Size(max = 150, message = "Full name is too long")
                String fullName,
        @NotNull(message = "Role is required") Role role,
        @Size(max = 150, message = "Company name is too long") String companyName,
        @Size(max = 30, message = "Phone is too long") String phone) {}
