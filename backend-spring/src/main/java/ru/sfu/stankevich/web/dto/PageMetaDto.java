package ru.sfu.stankevich.web.dto;

public record PageMetaDto(
        int page,
        int limit,
        long total,
        int pages
) {
}
