package ru.sfu.stankevich.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.password.PasswordEncoder;
import ru.sfu.stankevich.domain.AuditLog;
import ru.sfu.stankevich.domain.Comment;
import ru.sfu.stankevich.domain.Machine;
import ru.sfu.stankevich.domain.Notification;
import ru.sfu.stankevich.domain.RepairRequest;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.repository.AuditLogRepository;
import ru.sfu.stankevich.repository.CommentRepository;
import ru.sfu.stankevich.repository.MachineRepository;
import ru.sfu.stankevich.repository.NotificationRepository;
import ru.sfu.stankevich.repository.RepairRequestRepository;
import ru.sfu.stankevich.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
class DevSeedRunnerTest {

    @Mock private UserRepository userRepository;
    @Mock private MachineRepository machineRepository;
    @Mock private RepairRequestRepository requestRepository;
    @Mock private CommentRepository commentRepository;
    @Mock private AuditLogRepository auditLogRepository;
    @Mock private NotificationRepository notificationRepository;
    @Mock private PasswordEncoder passwordEncoder;

    private DevSeedRunner runner;

    @BeforeEach
    void setUp() {
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        runner =
                new DevSeedRunner(
                        userRepository,
                        machineRepository,
                        requestRepository,
                        commentRepository,
                        auditLogRepository,
                        notificationRepository,
                        passwordEncoder,
                        devEnv);
    }

    @Test
    void seedsAllDemoEntitiesWithNewDemoPasswordOnEmptyDatabase() {
        when(passwordEncoder.encode("Stankevich2026!")).thenReturn("$2a$12$encoded");
        when(userRepository.findByEmail(anyString())).thenReturn(Optional.empty());
        when(userRepository.existsById(any(UUID.class))).thenReturn(false);
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        when(machineRepository.findByOwnerIdAndSerialNumber(any(), anyString()))
                .thenReturn(Optional.empty());
        when(machineRepository.findById(any())).thenReturn(Optional.empty());
        when(machineRepository.save(any(Machine.class))).thenAnswer(inv -> inv.getArgument(0));
        when(requestRepository.findById(any())).thenReturn(Optional.empty());
        when(requestRepository.save(any(RepairRequest.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(commentRepository.existsById(any())).thenReturn(false);
        when(auditLogRepository.existsById(any())).thenReturn(false);
        when(notificationRepository.existsById(any())).thenReturn(false);

        runner.run(null);

        verify(passwordEncoder, times(1)).encode("Stankevich2026!");
        verify(userRepository, times(5)).save(any(User.class));
        verify(machineRepository, times(3)).save(any(Machine.class));
        verify(requestRepository, times(3)).save(any(RepairRequest.class));
        verify(commentRepository, times(2)).save(any(Comment.class));
        verify(auditLogRepository, times(3)).save(any(AuditLog.class));
        verify(notificationRepository, times(3)).save(any(Notification.class));
    }

    @Test
    void upgradesLegacyPassword123HashAndReusesExistingUsers() {
        UUID customClient2Id = UUID.randomUUID();
        User existingClient2 =
                buildUser(customClient2Id, "client2@test.com", Role.CLIENT, "$2a$10$legacy");
        User existingManager =
                buildUser(UUID.randomUUID(), "manager@test.com", Role.MANAGER, "$2a$12$modern");
        User existingTech2 =
                buildUser(UUID.randomUUID(), "tech2@test.com", Role.TECHNICIAN, "$2a$12$modern");
        User existingClient1 =
                buildUser(
                        DevSeedRunner.CLIENT1_ID, "client@test.com", Role.CLIENT, "$2a$12$modern");
        User existingTech1 =
                buildUser(
                        DevSeedRunner.TECH1_ID, "tech1@test.com", Role.TECHNICIAN, "$2a$12$modern");

        when(userRepository.findByEmail("client@test.com"))
                .thenReturn(Optional.of(existingClient1));
        when(userRepository.findByEmail("manager@test.com"))
                .thenReturn(Optional.of(existingManager));
        when(userRepository.findByEmail("tech1@test.com")).thenReturn(Optional.of(existingTech1));
        when(userRepository.findByEmail("tech2@test.com")).thenReturn(Optional.of(existingTech2));
        when(userRepository.findByEmail("client2@test.com"))
                .thenReturn(Optional.of(existingClient2));
        when(passwordEncoder.matches("password123", "$2a$10$legacy")).thenReturn(true);
        when(passwordEncoder.matches("password123", "$2a$12$modern")).thenReturn(false);
        when(passwordEncoder.encode("Stankevich2026!")).thenReturn("$2a$12$upgraded");
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        when(machineRepository.findByOwnerIdAndSerialNumber(any(), anyString()))
                .thenReturn(Optional.empty());
        when(machineRepository.findById(any())).thenReturn(Optional.empty());
        when(machineRepository.save(any(Machine.class))).thenAnswer(inv -> inv.getArgument(0));
        when(requestRepository.findById(any())).thenReturn(Optional.empty());
        when(requestRepository.save(any(RepairRequest.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(commentRepository.existsById(any())).thenReturn(true);
        when(auditLogRepository.existsById(any())).thenReturn(true);
        when(notificationRepository.existsById(any())).thenReturn(true);

        runner.run(null);

        verify(userRepository, times(1)).save(existingClient2);
        assertThat(existingClient2.getPasswordHash()).isEqualTo("$2a$12$upgraded");
        verify(commentRepository, never()).save(any());
        verify(auditLogRepository, never()).save(any());
        verify(notificationRepository, never()).save(any());

        ArgumentCaptor<Machine> machineCaptor = ArgumentCaptor.forClass(Machine.class);
        verify(machineRepository, times(3)).save(machineCaptor.capture());
        assertThat(machineCaptor.getAllValues())
                .allSatisfy(m -> assertThat(m.getOwner().getId()).isEqualTo(customClient2Id));
    }

    @Test
    void refusesToExecuteWhenProdProfileIsActive() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("dev", "prod");
        DevSeedRunner prodRunner =
                new DevSeedRunner(
                        userRepository,
                        machineRepository,
                        requestRepository,
                        commentRepository,
                        auditLogRepository,
                        notificationRepository,
                        passwordEncoder,
                        prodEnv);

        assertThatThrownBy(() -> prodRunner.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("prod profile");
        verify(userRepository, never()).save(any());
    }

    private User buildUser(UUID id, String email, Role role, String hash) {
        User u = new User();
        u.setId(id);
        u.setEmail(email);
        u.setFullName(email);
        u.setRole(role);
        u.setPasswordHash(hash);
        u.setActive(true);
        return u;
    }
}
