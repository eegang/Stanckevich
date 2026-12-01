package ru.sfu.stankevich.web.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import ru.sfu.stankevich.domain.enums.RequestStatus;

import java.util.Map;

public record StatusStatsDto(
        @JsonProperty("new") long newCount,
        long inProgress,
        long paused,
        long done
) {
    public static StatusStatsDto fromMap(Map<RequestStatus, Long> counts) {
        return new StatusStatsDto(
                counts.getOrDefault(RequestStatus.NEW, 0L),
                counts.getOrDefault(RequestStatus.IN_PROGRESS, 0L),
                counts.getOrDefault(RequestStatus.PAUSED, 0L),
                counts.getOrDefault(RequestStatus.DONE, 0L)
        );
    }
}
