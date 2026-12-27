package ru.sfu.stankevich.service;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import ru.sfu.stankevich.domain.Notification;
import ru.sfu.stankevich.domain.RepairRequest;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.enums.NotificationType;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.repository.NotificationRepository;
import ru.sfu.stankevich.repository.UserRepository;

@Service
public class NotificationService {

    private final NotificationRepository notificationRepository;
    private final UserRepository userRepository;

    public NotificationService(
            NotificationRepository notificationRepository, UserRepository userRepository) {
        this.notificationRepository = notificationRepository;
        this.userRepository = userRepository;
    }

    public Notification create(
            User recipient,
            NotificationType type,
            String title,
            String message,
            RepairRequest request) {
        Notification notification = new Notification();
        notification.setUser(recipient);
        notification.setType(type);
        notification.setTitle(title);
        notification.setMessage(message);
        notification.setRequest(request);
        notification.setRead(false);
        return notificationRepository.save(notification);
    }

    public void notifyCommentParticipants(RepairRequest request, User author, boolean isInternal) {
        if (isInternal) {
            return;
        }

        Set<UUID> recipientIds = new LinkedHashSet<>();
        recipientIds.add(request.getClient().getId());
        if (request.getAssignedTo() != null) {
            recipientIds.add(request.getAssignedTo().getId());
        }
        for (User manager : userRepository.findAllByRoleAndActiveTrue(Role.MANAGER)) {
            recipientIds.add(manager.getId());
        }
        recipientIds.remove(author.getId());

        if (recipientIds.isEmpty()) {
            return;
        }

        String machineName = request.getMachine().getMachineName();
        String message =
                author.getFullName() + " добавил комментарий к заявке «" + machineName + "»";
        for (User recipient : userRepository.findAllById(recipientIds)) {
            create(
                    recipient,
                    NotificationType.COMMENT_ADDED,
                    "Новый комментарий",
                    message,
                    request);
        }
    }
}
