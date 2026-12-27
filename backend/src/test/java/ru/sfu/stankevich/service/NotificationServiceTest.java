package ru.sfu.stankevich.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.sfu.stankevich.domain.Machine;
import ru.sfu.stankevich.domain.Notification;
import ru.sfu.stankevich.domain.RepairRequest;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.enums.NotificationType;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.repository.NotificationRepository;
import ru.sfu.stankevich.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
class NotificationServiceTest {

    @Mock private NotificationRepository notificationRepository;
    @Mock private UserRepository userRepository;

    private NotificationService notificationService;

    @BeforeEach
    void setUp() {
        notificationService = new NotificationService(notificationRepository, userRepository);
    }

    @Test
    void createSavesUnreadNotification() {
        User recipient = user(UUID.randomUUID(), "Клиент", Role.CLIENT);
        RepairRequest request = request(recipient, null, "Станок 1К62");
        when(notificationRepository.save(any(Notification.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        Notification saved =
                notificationService.create(
                        recipient,
                        NotificationType.REQUEST_CREATED,
                        "Новая заявка",
                        "Создана",
                        request);

        assertThat(saved.isRead()).isFalse();
        assertThat(saved.getUser()).isEqualTo(recipient);
        assertThat(saved.getType()).isEqualTo(NotificationType.REQUEST_CREATED);
    }

    @Test
    void notifyCommentParticipantsSkipsInternalComments() {
        User client = user(UUID.randomUUID(), "Клиент", Role.CLIENT);
        RepairRequest req = request(client, null, "Фрезер");

        notificationService.notifyCommentParticipants(req, client, true);

        verify(userRepository, never()).findAllByRoleAndActiveTrue(any());
        verify(notificationRepository, never()).save(any());
    }

    @Test
    void notifyCommentParticipantsNotifiesUniqueParticipantsWithRussianText() {
        User client = user(UUID.randomUUID(), "Петров Алексей", Role.CLIENT);
        User tech = user(UUID.randomUUID(), "Иванов Игорь", Role.TECHNICIAN);
        User manager = user(UUID.randomUUID(), "Сидоров Олег", Role.MANAGER);
        RepairRequest req = request(client, tech, "Токарный 16К20");

        when(userRepository.findAllByRoleAndActiveTrue(Role.MANAGER)).thenReturn(List.of(manager));
        when(userRepository.findAllById(anyIterable())).thenReturn(List.of(tech, manager));
        when(notificationRepository.save(any(Notification.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        notificationService.notifyCommentParticipants(req, client, false);

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository, times(2)).save(captor.capture());
        assertThat(captor.getAllValues())
                .allSatisfy(
                        n -> {
                            assertThat(n.getTitle()).isEqualTo("Новый комментарий");
                            assertThat(n.getMessage())
                                    .isEqualTo(
                                            "Петров Алексей добавил комментарий к заявке «Токарный"
                                                    + " 16К20»");
                        });
    }

    @Test
    void notifyCommentParticipantsSkipsWhenAuthorIsOnlyParticipant() {
        User client = user(UUID.randomUUID(), "Клиент", Role.CLIENT);
        RepairRequest req = request(client, null, "Пресс");
        when(userRepository.findAllByRoleAndActiveTrue(Role.MANAGER)).thenReturn(List.of());

        notificationService.notifyCommentParticipants(req, client, false);

        verify(userRepository, never()).findAllById(anyIterable());
        verify(notificationRepository, never()).save(any());
    }

    private User user(UUID id, String name, Role role) {
        User u = new User();
        u.setId(id);
        u.setFullName(name);
        u.setRole(role);
        return u;
    }

    private RepairRequest request(User client, User tech, String machineName) {
        Machine machine = new Machine();
        machine.setId(UUID.randomUUID());
        machine.setMachineName(machineName);

        RepairRequest req = new RepairRequest();
        req.setId(UUID.randomUUID());
        req.setClient(client);
        req.setAssignedTo(tech);
        req.setMachine(machine);
        return req;
    }
}
