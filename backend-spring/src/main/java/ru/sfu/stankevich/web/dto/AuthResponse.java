package ru.sfu.stankevich.web.dto;

public record AuthResponse(
        UserDto user,
        String token
) {
}
