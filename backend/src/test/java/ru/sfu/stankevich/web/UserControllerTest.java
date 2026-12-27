package ru.sfu.stankevich.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.UserAuditLog;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.error.ApiException;
import ru.sfu.stankevich.repository.RepairRequestRepository;
import ru.sfu.stankevich.repository.UserAuditLogRepository;
import ru.sfu.stankevich.repository.UserRepository;
import ru.sfu.stankevich.security.UserPrincipal;
import ru.sfu.stankevich.web.dto.CreateUserPayload;
import ru.sfu.stankevich.web.dto.ResetPasswordPayload;
import ru.sfu.stankevich.web.dto.TechnicianOptionDto;
import ru.sfu.stankevich.web.dto.UpdateUserPayload;
import ru.sfu.stankevich.web.dto.UserAuditLogDto;
import ru.sfu.stankevich.web.dto.UserDto;

@ExtendWith(MockitoExtension.class)
class UserControllerTest {

    @Mock private UserRepository userRepository;
    @Mock private UserAuditLogRepository userAuditLogRepository;
    @Mock private RepairRequestRepository repairRequestRepository;
    @Mock private PasswordEncoder passwordEncoder;

    private UserController controller;

    @BeforeEach
    void setUp() {
        controller =
                new UserController(
                        userRepository,
                        userAuditLogRepository,
                        repairRequestRepository,
                        passwordEncoder,
                        new ObjectMapper());
    }

    @Test
    void listUsersAndTechniciansEnforceStrictRbacAndMinimalDto() {
        UUID managerId = UUID.randomUUID();
        UUID techId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        User tech = buildUser(techId, "tech@test.com", "Техник", Role.TECHNICIAN, true);
        User manager = buildUser(managerId, "m@test.com", "Менеджер", Role.MANAGER, true);

        UserPrincipal clientPrincipal = principal(clientId, Role.CLIENT);
        UserPrincipal techPrincipal = principal(techId, Role.TECHNICIAN);
        UserPrincipal managerPrincipal = principal(managerId, Role.MANAGER);

        assertThatThrownBy(() -> controller.listUsers(clientPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        assertThatThrownBy(() -> controller.listUsers(null))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        when(userRepository.findById(techId)).thenReturn(Optional.of(tech));
        assertThat(controller.listUsers(techPrincipal)).hasSize(1);

        when(userRepository.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(manager, tech));
        assertThat(controller.listUsers(managerPrincipal)).hasSize(2);

        // S5: Both CLIENT and TECHNICIAN blocked from /users/technicians
        assertThatThrownBy(() -> controller.listTechnicians(clientPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        assertThatThrownBy(() -> controller.listTechnicians(techPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        when(userRepository.findAllByRoleAndActiveTrueOrderByFullNameAsc(Role.TECHNICIAN))
                .thenReturn(List.of(tech));
        List<TechnicianOptionDto> options = controller.listTechnicians(managerPrincipal);
        assertThat(options).hasSize(1);
        assertThat(options.get(0).id()).isEqualTo(techId);
        assertThat(options.get(0).fullName()).isEqualTo("Техник");
    }

    @Test
    void createUserRequiresManagerChecksDuplicateLogsAuditWithoutPassword() {
        UUID managerId = UUID.randomUUID();
        User managerRef = buildUser(managerId, "m@test.com", "Manager", Role.MANAGER, true);
        UserPrincipal clientPrincipal = principal(UUID.randomUUID(), Role.CLIENT);
        UserPrincipal managerPrincipal = principal(managerId, Role.MANAGER);

        CreateUserPayload payload =
                new CreateUserPayload(
                        "  Tech.New@Test.COM ",
                        "StrongPass2026!",
                        "  Иванов Иван  ",
                        Role.TECHNICIAN,
                        "  СФУ  ",
                        "  ");

        assertThatThrownBy(() -> controller.createUser(payload, clientPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        when(userRepository.existsByEmail("tech.new@test.com")).thenReturn(true);
        assertThatThrownBy(() -> controller.createUser(payload, managerPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.CONFLICT));

        when(userRepository.existsByEmail("tech.new@test.com")).thenReturn(false);
        when(passwordEncoder.encode("StrongPass2026!")).thenReturn("$2a$12$hash");
        when(userRepository.getReferenceById(managerId)).thenReturn(managerRef);
        when(userRepository.saveAndFlush(any(User.class)))
                .thenAnswer(
                        inv -> {
                            User u = inv.getArgument(0);
                            u.setId(UUID.randomUUID());
                            return u;
                        });

        UserDto created = controller.createUser(payload, managerPrincipal);
        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).saveAndFlush(userCaptor.capture());

        ArgumentCaptor<UserAuditLog> auditCaptor = ArgumentCaptor.forClass(UserAuditLog.class);
        verify(userAuditLogRepository).save(auditCaptor.capture());
        UserAuditLog audit = auditCaptor.getValue();

        assertThat(created.email()).isEqualTo("tech.new@test.com");
        assertThat(created.role()).isEqualTo(Role.TECHNICIAN);
        assertThat(created.isActive()).isTrue();
        assertThat(created.version()).isEqualTo(0L);
        assertThat(userCaptor.getValue().getCompanyName()).isEqualTo("СФУ");
        assertThat(userCaptor.getValue().getPhone()).isNull();
        assertThat(audit.getAction()).isEqualTo("user_created");
        assertThat(audit.getNewValue())
                .contains("tech.new@test.com")
                .doesNotContain("StrongPass2026!")
                .doesNotContain("$2a$12$hash");
    }

    @Test
    void updateUserBlocksSelfLastManagerActiveTechAndStaleVersion() {
        UUID managerId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        User managerRef = buildUser(managerId, "m@test.com", "Manager", Role.MANAGER, true);
        UserPrincipal managerPrincipal = principal(managerId, Role.MANAGER);
        UserPrincipal techPrincipal = principal(targetId, Role.TECHNICIAN);

        assertThatThrownBy(
                        () ->
                                controller.updateUser(
                                        targetId,
                                        new UpdateUserPayload(null, null, null, null, false),
                                        techPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        // Self-disable blocked -> 400
        assertThatThrownBy(
                        () ->
                                controller.updateUser(
                                        managerId,
                                        new UpdateUserPayload(null, null, null, null, false),
                                        managerPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));

        // Self-demote blocked -> 400
        assertThatThrownBy(
                        () ->
                                controller.updateUser(
                                        managerId,
                                        new UpdateUserPayload(
                                                null, null, null, Role.TECHNICIAN, null),
                                        managerPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));

        // Missing user -> 404
        when(userRepository.findById(targetId)).thenReturn(Optional.empty());
        assertThatThrownBy(
                        () ->
                                controller.updateUser(
                                        targetId,
                                        new UpdateUserPayload("Name", null, null, null, null),
                                        managerPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.NOT_FOUND));

        // P3: stale version -> 409
        User versionedUser = buildUser(targetId, "v@test.com", "Versioned", Role.CLIENT, true);
        versionedUser.setVersion(2L);
        when(userRepository.findById(targetId)).thenReturn(Optional.of(versionedUser));
        assertThatThrownBy(
                        () ->
                                controller.updateUser(
                                        targetId,
                                        new UpdateUserPayload("Name", null, null, null, null, 1L),
                                        managerPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.CONFLICT));

        // S11: Demoting/deactivating last active manager blocked via pessimistic lock
        User otherManager = buildUser(targetId, "m2@test.com", "Other Manager", Role.MANAGER, true);
        when(userRepository.findById(targetId)).thenReturn(Optional.of(otherManager));
        when(userRepository.findActiveByRoleForUpdate(Role.MANAGER))
                .thenReturn(List.of(otherManager));

        assertThatThrownBy(
                        () ->
                                controller.updateUser(
                                        targetId,
                                        new UpdateUserPayload(null, null, null, null, false),
                                        managerPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                            assertThat(apiEx.getDetail()).contains("last active manager");
                        });

        // M-2.2: Deactivating/demoting technician with active requests blocked -> 400
        User busyTech = buildUser(targetId, "t@test.com", "Busy Tech", Role.TECHNICIAN, true);
        when(userRepository.findById(targetId)).thenReturn(Optional.of(busyTech));
        when(repairRequestRepository.countByAssignedToIdAndStatusIn(eq(targetId), any()))
                .thenReturn(2L);
        assertThatThrownBy(
                        () ->
                                controller.updateUser(
                                        targetId,
                                        new UpdateUserPayload(null, null, null, null, false),
                                        managerPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                            assertThat(apiEx.getDetail())
                                    .isEqualTo(
                                            "Cannot deactivate or demote technician with active"
                                                    + " requests");
                        });
        verify(userAuditLogRepository, never()).save(any());

        User existing = buildUser(targetId, "u@test.com", "Old Name", Role.CLIENT, true);
        when(userRepository.findById(targetId)).thenReturn(Optional.of(existing));

        // Blank fullName -> 400
        assertThatThrownBy(
                        () ->
                                controller.updateUser(
                                        targetId,
                                        new UpdateUserPayload("   ", null, null, null, null),
                                        managerPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));

        when(userRepository.getReferenceById(managerId)).thenReturn(managerRef);
        when(userRepository.saveAndFlush(existing)).thenReturn(existing);
        UserDto updated =
                controller.updateUser(
                        targetId,
                        new UpdateUserPayload(
                                "  New Name  ",
                                "  ООО Завод ",
                                " +7900 ",
                                Role.TECHNICIAN,
                                false,
                                0L),
                        managerPrincipal);

        assertThat(updated.fullName()).isEqualTo("New Name");
        assertThat(updated.companyName()).isEqualTo("ООО Завод");
        assertThat(updated.phone()).isEqualTo("+7900");
        assertThat(updated.role()).isEqualTo(Role.TECHNICIAN);
        assertThat(updated.isActive()).isFalse();
        assertThat(existing.getTokenVersion()).isEqualTo(1);

        ArgumentCaptor<UserAuditLog> auditCaptor = ArgumentCaptor.forClass(UserAuditLog.class);
        verify(userAuditLogRepository).save(auditCaptor.capture());
        assertThat(auditCaptor.getValue().getAction()).isEqualTo("user_updated");
        assertThat(auditCaptor.getValue().getOldValue()).contains("\"role\":\"client\"");
        assertThat(auditCaptor.getValue().getNewValue()).contains("\"role\":\"technician\"");
    }

    @Test
    void resetPasswordAndListAuditLogsRequireManagerRevokeSessionsAndMaskSecrets() {
        UUID managerId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        User manager = buildUser(managerId, "m@test.com", "Manager", Role.MANAGER, true);
        User target = buildUser(targetId, "c@test.com", "Client", Role.CLIENT, true);
        UserPrincipal managerPrincipal = principal(managerId, Role.MANAGER);
        UserPrincipal clientPrincipal = principal(targetId, Role.CLIENT);

        assertThatThrownBy(
                        () ->
                                controller.resetPassword(
                                        targetId,
                                        new ResetPasswordPayload("NewStrong2026!"),
                                        clientPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        // Self-reset blocked -> 400 (must use /auth/change-password)
        assertThatThrownBy(
                        () ->
                                controller.resetPassword(
                                        managerId,
                                        new ResetPasswordPayload("NewStrong2026!"),
                                        managerPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                            assertThat(apiEx.getDetail())
                                    .isEqualTo(
                                            "Managers must use change-password for their own"
                                                    + " account");
                        });

        when(userRepository.findById(targetId)).thenReturn(Optional.of(target));
        when(passwordEncoder.encode("NewStrong2026!")).thenReturn("$2a$12$newhash");
        when(userRepository.saveAndFlush(target)).thenReturn(target);
        when(userRepository.getReferenceById(managerId)).thenReturn(manager);

        controller.resetPassword(
                targetId, new ResetPasswordPayload("NewStrong2026!"), managerPrincipal);

        assertThat(target.getPasswordHash()).isEqualTo("$2a$12$newhash");
        assertThat(target.getTokenVersion()).isEqualTo(1);

        ArgumentCaptor<UserAuditLog> auditCaptor = ArgumentCaptor.forClass(UserAuditLog.class);
        verify(userAuditLogRepository).save(auditCaptor.capture());
        assertThat(auditCaptor.getValue().getAction()).isEqualTo("password_reset");
        assertThat(auditCaptor.getValue().getNewValue())
                .doesNotContain("NewStrong2026!")
                .doesNotContain("$2a$12$newhash");

        assertThatThrownBy(() -> controller.listAuditLogs(20, clientPrincipal))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        UserAuditLog entry = new UserAuditLog();
        entry.setId(UUID.randomUUID());
        entry.setTargetUser(target);
        entry.setPerformedBy(manager);
        entry.setAction("password_reset");
        entry.setCreatedAt(Instant.now());
        when(userAuditLogRepository.findAllByOrderByCreatedAtDesc(PageRequest.of(0, 20)))
                .thenReturn(List.of(entry));

        List<UserAuditLogDto> logs = controller.listAuditLogs(20, managerPrincipal);
        assertThat(logs).hasSize(1);
        assertThat(logs.get(0).targetUserEmail()).isEqualTo("c@test.com");
        assertThat(logs.get(0).performedByName()).isEqualTo("Manager");
    }

    private UserPrincipal principal(UUID id, Role role) {
        return new UserPrincipal(id, "u@test.com", "User", role, true);
    }

    private User buildUser(UUID id, String email, String name, Role role, boolean active) {
        User u = new User();
        u.setId(id);
        u.setEmail(email);
        u.setFullName(name);
        u.setRole(role);
        u.setActive(active);
        u.setVersion(0L);
        u.setCreatedAt(Instant.now());
        return u;
    }
}
