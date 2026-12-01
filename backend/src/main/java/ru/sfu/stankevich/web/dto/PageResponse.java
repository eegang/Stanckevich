package ru.sfu.stankevich.web.dto;

import java.util.List;

public record PageResponse<T>(
        List<T> data,
        PageMetaDto meta
) {
}
