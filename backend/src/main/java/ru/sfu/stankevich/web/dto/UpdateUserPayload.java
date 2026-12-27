package ru.sfu.stankevich.web.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Size;
import ru.sfu.stankevich.domain.enums.Role;

public record UpdateUserPayload(
        @Size(max = 150, message = "Full name is too long") String fullName,
        @Size(max = 150, message = "Company name is too long") String companyName,
        @Size(max = 30, message = "Phone is too long") String phone,
        Role role,
        @JsonProperty("is_active") Boolean isActive,
        Long version) {

    public UpdateUserPayload(
            String fullName, String companyName, String phone, Role role, Boolean isActive) {
        this(fullName, companyName, phone, role, isActive, null);
    }
}
