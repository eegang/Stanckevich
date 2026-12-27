package ru.sfu.stankevich.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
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
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.error.ApiException;
import ru.sfu.stankevich.repository.UserRepository;
import ru.sfu.stankevich.security.JwtService;
import ru.sfu.stankevich.web.dto.ChangePasswordRequest;
import ru.sfu.stankevich.web.dto.LoginRequest;
import ru.sfu.stankevich.web.dto.RegisterRequest;
import ru.sfu.stankevich.web.dto.UserDto;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    private static final String DEMO_PWD = "Stankevich2026!";

    @Mock private UserRepository userRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private JwtService jwtService;

    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthService(userRepository, passwordEncoder, jwtService);
    }

    @Test
    void registerNormalizesEmailForcesClientRoleAndReturnsSession() {
        RegisterRequest payload =
                new RegisterRequest(
                        "  Client.New@Test.COM ",
                        DEMO_PWD,
                        "  Иванов Иван  ",
                        "  ООО Станок  ",
                        "  ");
        UUID createdId = UUID.randomUUID();

        when(userRepository.existsByEmail("client.new@test.com")).thenReturn(false);
        when(passwordEncoder.encode(DEMO_PWD)).thenReturn("$2a$12$hashed");
        when(userRepository.save(any(User.class)))
                .thenAnswer(
                        inv -> {
                            User u = inv.getArgument(0);
                            u.setId(createdId);
                            return u;
                        });
        when(jwtService.generateToken(createdId, 0)).thenReturn("jwt-token");

        AuthService.AuthSession session = authService.register(payload);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        User saved = captor.getValue();
        assertThat(saved.getEmail()).isEqualTo("client.new@test.com");
        assertThat(saved.getFullName()).isEqualTo("Иванов Иван");
        assertThat(saved.getCompanyName()).isEqualTo("ООО Станок");
        assertThat(saved.getPhone()).isNull();
        assertThat(saved.getRole()).isEqualTo(Role.CLIENT);
        assertThat(saved.isActive()).isTrue();
        assertThat(session.token()).isEqualTo("jwt-token");
        assertThat(session.tokenVersion()).isZero();
        assertThat(session.user().role()).isEqualTo(Role.CLIENT);
    }

    @Test
    void registerRejectsDuplicateEmail() {
        when(userRepository.existsByEmail("dup@test.com")).thenReturn(true);

        assertThatThrownBy(
                        () ->
                                authService.register(
                                        new RegisterRequest(
                                                "dup@test.com", DEMO_PWD, "Test User", null, null)))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                            assertThat(apiEx.getDetail()).isEqualTo("Email already registered");
                        });
    }

    @Test
    void loginSucceedsForActiveUserWithValidPasswordAndTokenVersion() {
        UUID userId = UUID.randomUUID();
        User user = buildUser(userId, "manager@test.com", "$2a$12$hash", Role.MANAGER, true);
        user.setTokenVersion(2);
        when(userRepository.findByEmail("manager@test.com")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches(DEMO_PWD, "$2a$12$hash")).thenReturn(true);
        when(jwtService.generateToken(userId, 2)).thenReturn("jwt-ok");

        AuthService.AuthSession session =
                authService.login(new LoginRequest(" MANAGER@Test.com ", DEMO_PWD));

        assertThat(session.token()).isEqualTo("jwt-ok");
        assertThat(session.tokenVersion()).isEqualTo(2);
        assertThat(session.user().email()).isEqualTo("manager@test.com");
    }

    @Test
    void loginRejectsWrongPasswordAndUnknownEmailWithDummyHash() {
        when(userRepository.findByEmail("missing@test.com")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> authService.login(new LoginRequest("missing@test.com", "pass")))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.UNAUTHORIZED));
        verify(passwordEncoder).matches("pass", AuthService.DUMMY_BCRYPT_HASH);

        User user = buildUser(UUID.randomUUID(), "u@test.com", "hash", Role.CLIENT, true);
        when(userRepository.findByEmail("u@test.com")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("wrong", "hash")).thenReturn(false);

        assertThatThrownBy(() -> authService.login(new LoginRequest("u@test.com", "wrong")))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                            assertThat(apiEx.getDetail()).isEqualTo("Invalid credentials");
                        });
    }

    @Test
    void loginRejectsDisabledAccountWithUnifiedUnauthorized() {
        User disabled = buildUser(UUID.randomUUID(), "off@test.com", "hash", Role.CLIENT, false);
        when(userRepository.findByEmail("off@test.com")).thenReturn(Optional.of(disabled));
        when(passwordEncoder.matches(DEMO_PWD, "hash")).thenReturn(true);

        assertThatThrownBy(() -> authService.login(new LoginRequest("off@test.com", DEMO_PWD)))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                            assertThat(apiEx.getDetail()).isEqualTo("Invalid credentials");
                        });
    }

    @Test
    void changePasswordVerifiesCurrentUpdatesHashIncrementsTokenVersion() {
        UUID userId = UUID.randomUUID();
        User user = buildUser(userId, "u@test.com", "$2a$12$old", Role.CLIENT, true);
        user.setTokenVersion(3);
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("WrongOld2025!", "$2a$12$old")).thenReturn(false);

        assertThatThrownBy(
                        () ->
                                authService.changePassword(
                                        userId,
                                        new ChangePasswordRequest("WrongOld2025!", "NewPass2026!")))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                            assertThat(apiEx.getDetail())
                                    .isEqualTo("Current password is incorrect");
                        });

        when(passwordEncoder.matches(DEMO_PWD, "$2a$12$old")).thenReturn(true);
        when(passwordEncoder.encode("NewStrong2026!")).thenReturn("$2a$12$new");
        when(userRepository.saveAndFlush(user)).thenReturn(user);
        when(jwtService.generateToken(userId, 4)).thenReturn("jwt-refreshed");

        AuthService.AuthSession refreshed =
                authService.changePassword(
                        userId, new ChangePasswordRequest(DEMO_PWD, "NewStrong2026!"));

        assertThat(user.getPasswordHash()).isEqualTo("$2a$12$new");
        assertThat(user.getTokenVersion()).isEqualTo(4);
        assertThat(refreshed.token()).isEqualTo("jwt-refreshed");
        assertThat(refreshed.tokenVersion()).isEqualTo(4);
    }

    @Test
    void logoutIncrementsTokenVersionToRevokeSessions() {
        UUID userId = UUID.randomUUID();
        User user = buildUser(userId, "u@test.com", "hash", Role.CLIENT, true);
        user.setTokenVersion(1);
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));

        authService.logout(userId);

        assertThat(user.getTokenVersion()).isEqualTo(2);
        verify(userRepository).save(user);
    }

    @Test
    void getMeReturnsDtoForActiveUserAndRejectsInactiveOrMissing() {
        UUID id = UUID.randomUUID();
        User active = buildUser(id, "active@test.com", "hash", Role.TECHNICIAN, true);
        when(userRepository.findById(id)).thenReturn(Optional.of(active));

        UserDto dto = authService.getMe(id);
        assertThat(dto.id()).isEqualTo(id);
        assertThat(dto.role()).isEqualTo(Role.TECHNICIAN);

        User inactive = buildUser(id, "active@test.com", "hash", Role.TECHNICIAN, false);
        when(userRepository.findById(id)).thenReturn(Optional.of(inactive));
        assertThatThrownBy(() -> authService.getMe(id))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.UNAUTHORIZED));

        UUID missingId = UUID.randomUUID();
        when(userRepository.findById(missingId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> authService.getMe(missingId))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.UNAUTHORIZED));
    }

    private User buildUser(UUID id, String email, String hash, Role role, boolean active) {
        User user = new User();
        user.setId(id);
        user.setEmail(email);
        user.setPasswordHash(hash);
        user.setFullName("Test User");
        user.setRole(role);
        user.setActive(active);
        return user;
    }
}
