package ru.sfu.stankevich.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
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
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.UserAuditLog;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.error.ApiException;
import ru.sfu.stankevich.repository.UserAuditLogRepository;
import ru.sfu.stankevich.repository.UserRepository;
import ru.sfu.stankevich.security.UserPrincipal;
import ru.sfu.stankevich.web.dto.CreateUserPayload;
import ru.sfu.stankevich.web.dto.TechnicianOptionDto;
import ru.sfu.stankevich.web.dto.UpdateUserPayload;
import ru.sfu.stankevich.web.dto.UserDto;

@ExtendWith(MockitoExtension.class)
class UserControllerTest {

    @Mock private UserRepository userRepository;
    @Mock private UserAuditLogRepository userAuditLogRepository;
    @Mock private PasswordEncoder passwordEncoder;

    private UserController controller;

    @BeforeEach
    void setUp() {
        controller =
                new UserController(
                        userRepository,
                        userAuditLogRepository,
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
                        "secret123",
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
        when(passwordEncoder.encode("secret123")).thenReturn("$2a$10$hash");
        when(userRepository.getReferenceById(managerId)).thenReturn(managerRef);
        when(userRepository.save(any(User.class)))
                .thenAnswer(
                        inv -> {
                            User u = inv.getArgument(0);
                            u.setId(UUID.randomUUID());
                            return u;
                        });

        UserDto created = controller.createUser(payload, managerPrincipal);
        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());

        ArgumentCaptor<UserAuditLog> auditCaptor = ArgumentCaptor.forClass(UserAuditLog.class);
        verify(userAuditLogRepository).save(auditCaptor.capture());
        UserAuditLog audit = auditCaptor.getValue();

        assertThat(created.email()).isEqualTo("tech.new@test.com");
        assertThat(created.role()).isEqualTo(Role.TECHNICIAN);
        assertThat(created.isActive()).isTrue();
        assertThat(userCaptor.getValue().getCompanyName()).isEqualTo("СФУ");
        assertThat(userCaptor.getValue().getPhone()).isNull();
        assertThat(audit.getAction()).isEqualTo("user_created");
        assertThat(audit.getNewValue())
                .contains("tech.new@test.com")
                .doesNotContain("secret123")
                .doesNotContain("$2a$10$hash");
    }

    @Test
    void updateUserBlocksSelfAndLastManagerRevokesTokensAndLogsAudit() {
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
        when(userRepository.save(existing)).thenReturn(existing);
        UserDto updated =
                controller.updateUser(
                        targetId,
                        new UpdateUserPayload(
                                "  New Name  ", "  ООО Завод ", " +7900 ", Role.TECHNICIAN, false),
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
        u.setCreatedAt(Instant.now());
        return u;
    }
}
