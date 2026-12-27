package ru.sfu.stankevich.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
class ProdBootstrapRunnerTest {

    @Mock private UserRepository userRepository;
    @Mock private PasswordEncoder passwordEncoder;

    @Test
    void doesNothingWhenBootstrapCredentialsAreNotConfigured() {
        ProdBootstrapRunner runner = createRunner("", "", "");

        runner.run(null);

        verify(userRepository, never()).findAllByRoleAndActiveTrue(any());
        verify(userRepository, never()).save(any());
    }

    @Test
    void failsFastOnIncompleteOrInvalidBootstrapCredentials() {
        assertThatThrownBy(() -> createRunner("admin@company.ru", "", "").run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("configured together");

        assertThatThrownBy(() -> createRunner("", "StrongPass123", "").run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("configured together");

        assertThatThrownBy(() -> createRunner("not-an-email", "StrongPass123", "").run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Invalid BOOTSTRAP_MANAGER_EMAIL");

        assertThatThrownBy(() -> createRunner("admin@company.ru", "12345", "").run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("between 6 and 72");

        assertThatThrownBy(() -> createRunner("admin@company.ru", "a".repeat(73), "").run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("between 6 and 72");
    }

    @Test
    void createsInitialManagerWhenNoActiveManagerExists() {
        when(userRepository.findAllByRoleAndActiveTrue(Role.MANAGER)).thenReturn(List.of());
        when(userRepository.existsByEmail("admin@company.ru")).thenReturn(false);
        when(passwordEncoder.encode("StrongPass123")).thenReturn("$2a$10$hashed");

        ProdBootstrapRunner runner =
                createRunner("  Admin@Company.RU ", "StrongPass123", "  Главный менеджер  ");
        runner.run(null);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        User saved = captor.getValue();
        assertThat(saved.getEmail()).isEqualTo("admin@company.ru");
        assertThat(saved.getPasswordHash()).isEqualTo("$2a$10$hashed");
        assertThat(saved.getFullName()).isEqualTo("Главный менеджер");
        assertThat(saved.getRole()).isEqualTo(Role.MANAGER);
        assertThat(saved.isActive()).isTrue();
    }

    @Test
    void skipsCreationWhenActiveManagerOrEmailAlreadyExists() {
        User existingManager = new User();
        existingManager.setId(UUID.randomUUID());
        existingManager.setRole(Role.MANAGER);
        existingManager.setActive(true);
        when(userRepository.findAllByRoleAndActiveTrue(Role.MANAGER))
                .thenReturn(List.of(existingManager));

        createRunner("admin@company.ru", "StrongPass123", "").run(null);
        verify(userRepository, never()).save(any());

        when(userRepository.findAllByRoleAndActiveTrue(Role.MANAGER)).thenReturn(List.of());
        when(userRepository.existsByEmail("admin@company.ru")).thenReturn(true);

        createRunner("admin@company.ru", "StrongPass123", "").run(null);
        verify(userRepository, never()).save(any());
    }

    private ProdBootstrapRunner createRunner(String email, String password, String fullName) {
        AppProperties properties = new AppProperties();
        properties.getBootstrap().setManagerEmail(email);
        properties.getBootstrap().setManagerPassword(password);
        properties.getBootstrap().setManagerFullName(fullName);
        return new ProdBootstrapRunner(properties, userRepository, passwordEncoder);
    }
}
