package ru.sfu.stankevich.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ru.sfu.stankevich.domain.enums.RequestStatus;
import ru.sfu.stankevich.security.UserPrincipal;
import ru.sfu.stankevich.service.RequestService;
import ru.sfu.stankevich.web.dto.AssignTechnicianPayload;
import ru.sfu.stankevich.web.dto.CreateRequestPayload;
import ru.sfu.stankevich.web.dto.PageResponse;
import ru.sfu.stankevich.web.dto.PeriodReportDto;
import ru.sfu.stankevich.web.dto.ReplaceRequestPayload;
import ru.sfu.stankevich.web.dto.RequestDetailDto;
import ru.sfu.stankevich.web.dto.RequestDto;
import ru.sfu.stankevich.web.dto.StatusStatsDto;
import ru.sfu.stankevich.web.dto.UpdateRequestPayload;
import ru.sfu.stankevich.web.dto.UpdateStatusPayload;

@RestController
@RequestMapping("/requests")
@Validated
public class RequestController {

    private final RequestService requestService;

    public RequestController(RequestService requestService) {
        this.requestService = requestService;
    }

    @GetMapping
    public PageResponse<RequestDto> list(
            @RequestParam(defaultValue = "1") @Min(1) @Max(1000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit,
            @RequestParam(required = false) RequestStatus status,
            @RequestParam(required = false) @Size(max = 200, message = "Search query is too long")
                    String search,
            @RequestParam(defaultValue = "created_at") String sort,
            @RequestParam(defaultValue = "desc") String order,
            @RequestParam(name = "client_id", required = false) UUID clientId,
            @RequestParam(name = "assigned_to", required = false) UUID assignedTo,
            @RequestParam(required = false) Boolean unassigned,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        return requestService.list(
                page,
                limit,
                status,
                search,
                sort,
                order,
                clientId,
                assignedTo,
                unassigned,
                currentUser);
    }

    @GetMapping("/stats")
    public StatusStatsDto stats(
            @RequestParam(name = "filter_id", required = false) UUID filterId,
            @RequestParam(name = "filter_type", required = false) String filterType,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        return requestService.getStats(filterId, filterType, currentUser);
    }

    @GetMapping("/workload")
    public List<PeriodReportDto.TechnicianWorkloadDto> workload(
            @AuthenticationPrincipal UserPrincipal currentUser) {
        return requestService.getTechnicianWorkload(currentUser);
    }

    @GetMapping("/report")
    public PeriodReportDto report(
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        return requestService.getReport(from, to, currentUser);
    }

    @GetMapping("/{id}")
    public RequestDetailDto getById(
            @PathVariable UUID id, @AuthenticationPrincipal UserPrincipal currentUser) {
        return requestService.getById(id, currentUser);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RequestDto create(
            @Valid @RequestBody CreateRequestPayload payload,
            @RequestHeader(value = "Idempotency-Key", required = false)
                    @Size(max = 128, message = "Idempotency-Key must be at most 128 characters")
                    String idempotencyKey,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        return requestService.create(payload, idempotencyKey, currentUser);
    }

    @PutMapping("/{id}")
    public RequestDto replace(
            @PathVariable UUID id,
            @Valid @RequestBody ReplaceRequestPayload payload,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        return requestService.replace(id, payload, currentUser);
    }

    @PatchMapping("/{id}")
    public RequestDto patch(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateRequestPayload payload,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        return requestService.patch(id, payload, currentUser);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id, @AuthenticationPrincipal UserPrincipal currentUser) {
        requestService.delete(id, currentUser);
    }

    @PostMapping("/{id}/assign")
    public RequestDto assign(
            @PathVariable UUID id,
            @Valid @RequestBody AssignTechnicianPayload payload,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        return requestService.assign(id, payload, currentUser);
    }

    @PostMapping("/{id}/status")
    public RequestDto updateStatus(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateStatusPayload payload,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        return requestService.updateStatus(id, payload, currentUser);
    }
}
