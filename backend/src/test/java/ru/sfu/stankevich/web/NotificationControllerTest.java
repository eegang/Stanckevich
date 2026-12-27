package ru.sfu.stankevich.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import ru.sfu.stankevich.domain.Notification;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.enums.NotificationType;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.error.ApiException;
import ru.sfu.stankevich.repository.NotificationRepository;
import ru.sfu.stankevich.security.UserPrincipal;
import ru.sfu.stankevich.web.dto.NotificationDto;

@ExtendWith(MockitoExtension.class)
class NotificationControllerTest {

    @Mock private NotificationRepository notificationRepository;

    private NotificationController controller;

    @BeforeEach
    void setUp() {
        controller = new NotificationController(notificationRepository);
    }

    @Test
    void listUsesPageableSqlLimitAndReturnsDtos() {
        UUID userId = UUID.randomUUID();
        UserPrincipal principal =
                new UserPrincipal(userId, "u@test.com", "User", Role.CLIENT, true);
        User user = new User();
        user.setId(userId);

        Notification n = new Notification();
        n.setId(UUID.randomUUID());
        n.setUser(user);
        n.setType(NotificationType.STATUS_CHANGED);
        n.setTitle("Статус заявки изменён");
        n.setMessage("Готово");
        n.setRead(false);
        n.setCreatedAt(Instant.now());

        when(notificationRepository.findAllByUserIdOrderByCreatedAtDesc(
                        userId, PageRequest.of(0, 25)))
                .thenReturn(List.of(n));

        List<NotificationDto> result = controller.list(25, principal);
        assertThat(result).hasSize(1);
        assertThat(result.get(0).title()).isEqualTo("Статус заявки изменён");
        verify(notificationRepository)
                .findAllByUserIdOrderByCreatedAtDesc(userId, PageRequest.of(0, 25));
    }

    @Test
    void unreadCountMarkReadAndMarkAllReadWorkCorrectly() {
        UUID userId = UUID.randomUUID();
        UUID notifId = UUID.randomUUID();
        UserPrincipal principal =
                new UserPrincipal(userId, "u@test.com", "User", Role.MANAGER, true);
        User user = new User();
        user.setId(userId);

        when(notificationRepository.countByUserIdAndReadFalse(userId)).thenReturn(4L);
        assertThat(controller.unreadCount(principal)).isEqualTo(4L);

        when(notificationRepository.findByIdAndUserId(notifId, userId))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> controller.markRead(notifId, principal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.NOT_FOUND));

        Notification n = new Notification();
        n.setId(notifId);
        n.setUser(user);
        n.setType(NotificationType.REQUEST_CREATED);
        n.setTitle("Новая заявка");
        n.setMessage("Текст");
        n.setRead(false);
        n.setCreatedAt(Instant.now());

        when(notificationRepository.findByIdAndUserId(notifId, userId)).thenReturn(Optional.of(n));
        when(notificationRepository.save(n)).thenReturn(n);

        NotificationDto marked = controller.markRead(notifId, principal);
        assertThat(marked.isRead()).isTrue();

        Map<String, Boolean> allRead = controller.markAllRead(principal);
        assertThat(allRead).containsEntry("success", true);
        verify(notificationRepository).markAllReadByUserId(userId);
    }
}
