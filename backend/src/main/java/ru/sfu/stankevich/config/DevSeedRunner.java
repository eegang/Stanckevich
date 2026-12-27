package ru.sfu.stankevich.config;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ru.sfu.stankevich.domain.AuditLog;
import ru.sfu.stankevich.domain.Comment;
import ru.sfu.stankevich.domain.Machine;
import ru.sfu.stankevich.domain.Notification;
import ru.sfu.stankevich.domain.RepairRequest;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.enums.NotificationType;
import ru.sfu.stankevich.domain.enums.RequestStatus;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.repository.AuditLogRepository;
import ru.sfu.stankevich.repository.CommentRepository;
import ru.sfu.stankevich.repository.MachineRepository;
import ru.sfu.stankevich.repository.NotificationRepository;
import ru.sfu.stankevich.repository.RepairRequestRepository;
import ru.sfu.stankevich.repository.UserRepository;

/**
 * Идемпотентное наполнение демо-данными для профилей {@code dev} и {@code test}.
 *
 * <p>Заменяет Flyway-сид {@code V003__seed_data.sql}, чтобы переключение между {@code prod} и
 * {@code dev} никогда не нарушало валидацию истории миграций и не приводило к ошибкам внешних
 * ключей при уже существующих email.
 */
@Component
@Profile({"dev & !prod", "test & !prod"})
@Order(1)
public class DevSeedRunner implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(DevSeedRunner.class);

    static final UUID CLIENT1_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    static final UUID MANAGER_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    static final UUID TECH1_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    static final UUID TECH2_ID = UUID.fromString("44444444-4444-4444-4444-444444444444");
    static final UUID CLIENT2_ID = UUID.fromString("55555555-5555-5555-5555-555555555555");

    static final UUID MACHINE1_ID = UUID.fromString("aaaa1111-1111-1111-1111-111111111111");
    static final UUID MACHINE2_ID = UUID.fromString("aaaa2222-2222-2222-2222-222222222222");
    static final UUID MACHINE3_ID = UUID.fromString("aaaa3333-3333-3333-3333-333333333333");

    static final UUID REQUEST1_ID = UUID.fromString("bbbb1111-1111-1111-1111-111111111111");
    static final UUID REQUEST2_ID = UUID.fromString("bbbb2222-2222-2222-2222-222222222222");
    static final UUID REQUEST3_ID = UUID.fromString("bbbb3333-3333-3333-3333-333333333333");

    static final UUID COMMENT1_ID = UUID.fromString("cccc1111-1111-1111-1111-111111111111");
    static final UUID COMMENT2_ID = UUID.fromString("cccc2222-2222-2222-2222-222222222222");

    static final UUID AUDIT1_ID = UUID.fromString("eeee1111-1111-1111-1111-111111111111");
    static final UUID AUDIT2_ID = UUID.fromString("eeee2222-2222-2222-2222-222222222222");
    static final UUID AUDIT3_ID = UUID.fromString("eeee3333-3333-3333-3333-333333333333");

    static final UUID NOTIF1_ID = UUID.fromString("ffff1111-1111-1111-1111-111111111111");
    static final UUID NOTIF2_ID = UUID.fromString("ffff2222-2222-2222-2222-222222222222");
    static final UUID NOTIF3_ID = UUID.fromString("ffff3333-3333-3333-3333-333333333333");

    static final String DEMO_PASSWORD = "Stankevich2026!";
    private static final String LEGACY_DEMO_PASSWORD = "password123";

    private final UserRepository userRepository;
    private final MachineRepository machineRepository;
    private final RepairRequestRepository requestRepository;
    private final CommentRepository commentRepository;
    private final AuditLogRepository auditLogRepository;
    private final NotificationRepository notificationRepository;
    private final PasswordEncoder passwordEncoder;
    private final Environment environment;

    public DevSeedRunner(
            UserRepository userRepository,
            MachineRepository machineRepository,
            RepairRequestRepository requestRepository,
            CommentRepository commentRepository,
            AuditLogRepository auditLogRepository,
            NotificationRepository notificationRepository,
            PasswordEncoder passwordEncoder,
            Environment environment) {
        this.userRepository = userRepository;
        this.machineRepository = machineRepository;
        this.requestRepository = requestRepository;
        this.commentRepository = commentRepository;
        this.auditLogRepository = auditLogRepository;
        this.notificationRepository = notificationRepository;
        this.passwordEncoder = passwordEncoder;
        this.environment = environment;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (environment != null && environment.acceptsProfiles(Profiles.of("prod"))) {
            throw new IllegalStateException(
                    "DevSeedRunner must never execute when prod profile is active");
        }
        String[] cachedHash = new String[1];
        Supplier<String> demoHashSupplier =
                () -> {
                    if (cachedHash[0] == null) {
                        cachedHash[0] = passwordEncoder.encode(DEMO_PASSWORD);
                    }
                    return cachedHash[0];
                };

        ensureUser(
                CLIENT1_ID,
                "client@test.com",
                "Петров Алексей",
                "ООО \"ПромТех\"",
                "+7-913-555-0101",
                Role.CLIENT,
                demoHashSupplier);
        User manager =
                ensureUser(
                        MANAGER_ID,
                        "manager@test.com",
                        "Сидорова Елена",
                        null,
                        "+7-913-555-0102",
                        Role.MANAGER,
                        demoHashSupplier);
        ensureUser(
                TECH1_ID,
                "tech1@test.com",
                "Иванов Игорь",
                null,
                "+7-913-555-0103",
                Role.TECHNICIAN,
                demoHashSupplier);
        User tech2 =
                ensureUser(
                        TECH2_ID,
                        "tech2@test.com",
                        "Козлов Дмитрий",
                        null,
                        "+7-913-555-0104",
                        Role.TECHNICIAN,
                        demoHashSupplier);
        User client2 =
                ensureUser(
                        CLIENT2_ID,
                        "client2@test.com",
                        "Смирнов Виктор",
                        "АО \"СибМаш\"",
                        "+7-913-555-0105",
                        Role.CLIENT,
                        demoHashSupplier);

        Machine machine1 =
                ensureMachine(
                        MACHINE1_ID,
                        client2,
                        "SN-VM127-042",
                        "Фрезерный станок ВМ127",
                        "Фрезерный");
        Machine machine2 =
                ensureMachine(
                        MACHINE2_ID,
                        client2,
                        "SN-2N135-018",
                        "Сверлильный станок 2Н135",
                        "Сверлильный");
        Machine machine3 =
                ensureMachine(
                        MACHINE3_ID, client2, null, "Шлифовальный станок 3Г71", "Шлифовальный");

        RepairRequest req1 =
                ensureRequest(
                        REQUEST1_ID,
                        client2,
                        machine1,
                        tech2,
                        "Смирнов Виктор",
                        "Повышенная вибрация шпинделя при фрезеровании на высоких оборотах",
                        RequestStatus.IN_PROGRESS,
                        "Проверить биение шпинделя и подшипники");
        RepairRequest req2 =
                ensureRequest(
                        REQUEST2_ID,
                        client2,
                        machine2,
                        tech2,
                        "Смирнов Виктор",
                        "Течь масла из коробки подач",
                        RequestStatus.PAUSED,
                        "Заказан сальник 45x65x10");
        RepairRequest req3 =
                ensureRequest(
                        REQUEST3_ID,
                        client2,
                        machine3,
                        null,
                        "Смирнов Виктор",
                        "Плановое ТО магнитной плиты и гидросистемы",
                        RequestStatus.NEW,
                        null);

        ensureComment(
                COMMENT1_ID,
                req1,
                tech2,
                "Первичный осмотр выполнен, приступили к разборке узла.",
                false);
        ensureComment(
                COMMENT2_ID,
                req2,
                tech2,
                "Внутренняя заметка: согласовать замену манжеты со складом.",
                true);

        ensureAuditLog(
                AUDIT1_ID,
                req1,
                manager,
                "assigned",
                "new",
                "in_progress",
                "{\"assigned_to\": null}",
                "{\"assigned_to\": \"" + tech2.getId() + "\"}",
                null);
        ensureAuditLog(
                AUDIT2_ID,
                req2,
                tech2,
                "status_change",
                "in_progress",
                "paused",
                null,
                null,
                "Ожидаем поставку сальника");
        ensureAuditLog(AUDIT3_ID, req1, tech2, "comment_added", null, null, null, null, null);

        ensureNotification(
                NOTIF1_ID,
                tech2,
                req1,
                NotificationType.TECHNICIAN_ASSIGNED,
                "Назначена новая заявка",
                "Вам назначена заявка на станок «Фрезерный станок ВМ127»",
                true);
        ensureNotification(
                NOTIF2_ID,
                client2,
                req2,
                NotificationType.STATUS_CHANGED,
                "Статус заявки изменён",
                "Заявка по станку «Сверлильный станок 2Н135» переведена в статус paused",
                false);
        ensureNotification(
                NOTIF3_ID,
                manager,
                req3,
                NotificationType.REQUEST_CREATED,
                "Новая заявка",
                "Смирнов Виктор создал заявку на станок «Шлифовальный станок 3Г71»",
                false);

        LOG.info("Dev/test demo seed verified (idempotent)");
    }

    private User ensureUser(
            UUID defaultId,
            String email,
            String fullName,
            String companyName,
            String phone,
            Role role,
            Supplier<String> passwordHashSupplier) {
        Optional<User> existing = userRepository.findByEmail(email);
        if (existing.isPresent()) {
            User user = existing.get();
            if (user.getPasswordHash() != null
                    && passwordEncoder.matches(LEGACY_DEMO_PASSWORD, user.getPasswordHash())) {
                user.setPasswordHash(passwordHashSupplier.get());
                return userRepository.save(user);
            }
            return user;
        }

        User user = new User();
        user.setId(userRepository.existsById(defaultId) ? UUID.randomUUID() : defaultId);
        user.setEmail(email);
        user.setPasswordHash(passwordHashSupplier.get());
        user.setFullName(fullName);
        user.setCompanyName(companyName);
        user.setPhone(phone);
        user.setRole(role);
        user.setActive(true);
        return userRepository.save(user);
    }

    private Machine ensureMachine(
            UUID defaultId,
            User owner,
            String serialNumber,
            String machineName,
            String machineType) {
        if (serialNumber != null) {
            Optional<Machine> bySerial =
                    machineRepository.findByOwnerIdAndSerialNumber(owner.getId(), serialNumber);
            if (bySerial.isPresent()) {
                return bySerial.get();
            }
        }
        Optional<Machine> byId = machineRepository.findById(defaultId);
        if (byId.isPresent()) {
            return byId.get();
        }

        Machine machine = new Machine();
        machine.setId(defaultId);
        machine.setOwner(owner);
        machine.setSerialNumber(serialNumber);
        machine.setMachineName(machineName);
        machine.setMachineType(machineType);
        return machineRepository.save(machine);
    }

    private RepairRequest ensureRequest(
            UUID defaultId,
            User client,
            Machine machine,
            User assignedTo,
            String contactPerson,
            String description,
            RequestStatus status,
            String internalNotes) {
        Optional<RepairRequest> existing = requestRepository.findById(defaultId);
        if (existing.isPresent()) {
            return existing.get();
        }

        RepairRequest req = new RepairRequest();
        req.setId(defaultId);
        req.setClient(client);
        req.setMachine(machine);
        req.setAssignedTo(assignedTo);
        req.setContactPerson(contactPerson);
        req.setDescription(description);
        req.setStatus(status);
        req.setInternalNotes(internalNotes);
        return requestRepository.save(req);
    }

    private void ensureComment(
            UUID defaultId, RepairRequest request, User author, String body, boolean internal) {
        if (commentRepository.existsById(defaultId)) {
            return;
        }
        Comment comment = new Comment();
        comment.setId(defaultId);
        comment.setRequest(request);
        comment.setAuthor(author);
        comment.setBody(body);
        comment.setInternal(internal);
        commentRepository.save(comment);
    }

    private void ensureAuditLog(
            UUID defaultId,
            RepairRequest request,
            User performedBy,
            String action,
            String oldStatus,
            String newStatus,
            String oldValue,
            String newValue,
            String comment) {
        if (auditLogRepository.existsById(defaultId)) {
            return;
        }
        AuditLog log = new AuditLog();
        log.setId(defaultId);
        log.setRequest(request);
        log.setPerformedBy(performedBy);
        log.setAction(action);
        log.setOldStatus(oldStatus);
        log.setNewStatus(newStatus);
        log.setOldValue(oldValue);
        log.setNewValue(newValue);
        log.setComment(comment);
        auditLogRepository.save(log);
    }

    private void ensureNotification(
            UUID defaultId,
            User user,
            RepairRequest request,
            NotificationType type,
            String title,
            String message,
            boolean read) {
        if (notificationRepository.existsById(defaultId)) {
            return;
        }
        Notification notification = new Notification();
        notification.setId(defaultId);
        notification.setUser(user);
        notification.setRequest(request);
        notification.setType(type);
        notification.setTitle(title);
        notification.setMessage(message);
        notification.setRead(read);
        notificationRepository.save(notification);
    }
}
