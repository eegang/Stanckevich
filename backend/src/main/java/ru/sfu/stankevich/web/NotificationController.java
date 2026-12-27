package ru.sfu.stankevich.web;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.sfu.stankevich.domain.Notification;
import ru.sfu.stankevich.error.ApiException;
import ru.sfu.stankevich.repository.NotificationRepository;
import ru.sfu.stankevich.security.UserPrincipal;
import ru.sfu.stankevich.web.dto.NotificationDto;

@RestController
@RequestMapping("/notifications")
@Validated
public class NotificationController {

    private final NotificationRepository notificationRepository;

    public NotificationController(NotificationRepository notificationRepository) {
        this.notificationRepository = notificationRepository;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<NotificationDto> list(
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        return notificationRepository
                .findAllByUserIdOrderByCreatedAtDesc(currentUser.id(), PageRequest.of(0, limit))
                .stream()
                .map(NotificationDto::from)
                .toList();
    }

    @GetMapping("/unread-count")
    @Transactional(readOnly = true)
    public long unreadCount(@AuthenticationPrincipal UserPrincipal currentUser) {
        return notificationRepository.countByUserIdAndReadFalse(currentUser.id());
    }

    @PostMapping("/{id}/read")
    @Transactional
    public NotificationDto markRead(
            @PathVariable UUID id, @AuthenticationPrincipal UserPrincipal currentUser) {
        Notification notification =
                notificationRepository
                        .findByIdAndUserId(id, currentUser.id())
                        .orElseThrow(
                                () ->
                                        new ApiException(
                                                HttpStatus.NOT_FOUND, "Notification not found"));
        notification.setRead(true);
        Notification saved = notificationRepository.save(notification);
        return NotificationDto.from(saved);
    }

    @PostMapping("/read-all")
    @Transactional
    public Map<String, Boolean> markAllRead(@AuthenticationPrincipal UserPrincipal currentUser) {
        notificationRepository.markAllReadByUserId(currentUser.id());
        return Map.of("success", true);
    }
}
