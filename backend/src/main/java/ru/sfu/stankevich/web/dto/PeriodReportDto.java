package ru.sfu.stankevich.web.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record PeriodReportDto(
        Instant from,
        Instant to,
        long total,
        StatusStatsDto byStatus,
        List<TechnicianWorkloadDto> byTechnician,
        List<RequestDto> requests) {

    public PeriodReportDto {
        byTechnician = byTechnician == null ? List.of() : List.copyOf(byTechnician);
        requests = requests == null ? List.of() : List.copyOf(requests);
    }

    public record TechnicianWorkloadDto(
            UUID technicianId, String technicianName, long total, long active, long done) {}
}
