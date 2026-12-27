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
        List<RequestDto> requests,
        boolean truncated,
        int returnedCount) {

    public PeriodReportDto {
        byTechnician = byTechnician == null ? List.of() : List.copyOf(byTechnician);
        requests = requests == null ? List.of() : List.copyOf(requests);
    }

    public PeriodReportDto(
            Instant from,
            Instant to,
            long total,
            StatusStatsDto byStatus,
            List<TechnicianWorkloadDto> byTechnician,
            List<RequestDto> requests) {
        this(
                from,
                to,
                total,
                byStatus,
                byTechnician,
                requests,
                total > (requests == null ? 0 : requests.size()),
                requests == null ? 0 : requests.size());
    }

    public record TechnicianWorkloadDto(
            UUID technicianId, String technicianName, long total, long active, long done) {}
}
