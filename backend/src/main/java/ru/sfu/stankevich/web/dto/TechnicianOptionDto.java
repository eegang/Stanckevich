package ru.sfu.stankevich.web.dto;

import java.util.UUID;
import ru.sfu.stankevich.domain.User;

public record TechnicianOptionDto(UUID id, String fullName) {

    public static TechnicianOptionDto from(User user) {
        return new TechnicianOptionDto(user.getId(), user.getFullName());
    }
}
