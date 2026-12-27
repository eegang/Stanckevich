package ru.sfu.stankevich.web.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.enums.Role;

public record UserDto(
        UUID id,
        String email,
        String fullName,
        String companyName,
        String phone,
        Role role,
        @JsonProperty("is_active") boolean isActive,
        Long version,
        Instant createdAt) {
    public static UserDto from(User user) {
        return new UserDto(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getCompanyName(),
                user.getPhone(),
                user.getRole(),
                user.isActive(),
                user.getVersion(),
                user.getCreatedAt());
    }
}
