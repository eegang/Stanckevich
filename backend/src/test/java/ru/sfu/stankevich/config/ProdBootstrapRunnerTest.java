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
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.password.PasswordEncoder;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
class ProdBootstrapRunnerTest {

    private static final String STRONG_PASSWORD = "StrongMgr#2026!Secret";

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
    void failsFastOnIncompleteInvalidShortOrWeakBootstrapCredentials() {
        assertThatThrownBy(() -> createRunner("admin@company.ru", "", "").run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("configured together");

        assertThatThrownBy(() -> createRunner("", STRONG_PASSWORD, "").run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("configured together");

        assertThatThrownBy(() -> createRunner("not-an-email", STRONG_PASSWORD, "").run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Invalid BOOTSTRAP_MANAGER_EMAIL");

        assertThatThrownBy(() -> createRunner("admin@company.ru", "Short12345!", "").run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 12");

        // 37 Cyrillic characters = 74 UTF-8 bytes (> 72 byte BCrypt limit)
        assertThatThrownBy(() -> createRunner("admin@company.ru", "Ж".repeat(37), "").run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("72 UTF-8 bytes");

        assertThatThrownBy(() -> createRunner("admin@company.ru", "Password123456", "").run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("weak");

        assertThatThrownBy(() -> createRunner("admin@company.ru", "Change_me2026!", "").run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("weak");

        assertThatThrownBy(() -> createRunner("admin@company.ru", "Admin12345678!", "").run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("weak");
    }

    @Test
    void createsInitialManagerWhenNoActiveManagerExists() {
        when(userRepository.findAllByRoleAndActiveTrue(Role.MANAGER)).thenReturn(List.of());
        when(userRepository.existsByEmail("admin@company.ru")).thenReturn(false);
        when(passwordEncoder.encode(STRONG_PASSWORD)).thenReturn("$2a$10$hashed");

        ProdBootstrapRunner runner =
                createRunner("  Admin@Company.RU ", STRONG_PASSWORD, "  Главный менеджер  ");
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

        createRunner("admin@company.ru", STRONG_PASSWORD, "").run(null);
        verify(userRepository, never()).save(any());

        when(userRepository.findAllByRoleAndActiveTrue(Role.MANAGER)).thenReturn(List.of());
        when(userRepository.existsByEmail("admin@company.ru")).thenReturn(true);

        createRunner("admin@company.ru", STRONG_PASSWORD, "").run(null);
        verify(userRepository, never()).save(any());
    }

    @Test
    void corsConfigEnforcesStrictHttpsAndRejectsLocalhostOrHttpOutsideDevTest() {
        CorsConfig corsConfig = new CorsConfig();
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        MockEnvironment defaultEnv = new MockEnvironment();

        AppProperties emptyProps = new AppProperties();
        assertThat(corsConfig.corsConfigurationSource(emptyProps, prodEnv)).isNotNull();

        AppProperties httpProps = new AppProperties();
        httpProps.getCors().setAllowedOrigins(List.of("http://app.stankevich.ru"));
        assertThatThrownBy(() -> corsConfig.corsConfigurationSource(httpProps, defaultEnv))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("https://");

        AppProperties localhostProps = new AppProperties();
        localhostProps.getCors().setAllowedOrigins(List.of("https://localhost:5173"));
        assertThatThrownBy(() -> corsConfig.corsConfigurationSource(localhostProps, prodEnv))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Insecure CORS origin");

        AppProperties wildcardProps = new AppProperties();
        wildcardProps.getCors().setAllowedOrigins(List.of("*"));
        assertThatThrownBy(() -> corsConfig.corsConfigurationSource(wildcardProps, prodEnv))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Wildcard");

        AppProperties zeroHostProps = new AppProperties();
        zeroHostProps.getCors().setAllowedOrigins(List.of("https://0.0.0.0:5173"));
        assertThatThrownBy(() -> corsConfig.corsConfigurationSource(zeroHostProps, prodEnv))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Insecure CORS origin");

        AppProperties validProdProps = new AppProperties();
        validProdProps.getCors().setAllowedOrigins(List.of("https://app.stankevich.ru/"));
        assertThat(corsConfig.corsConfigurationSource(validProdProps, prodEnv)).isNotNull();
    }

    private ProdBootstrapRunner createRunner(String email, String password, String fullName) {
        AppProperties properties = new AppProperties();
        properties.getBootstrap().setManagerEmail(email);
        properties.getBootstrap().setManagerPassword(password);
        properties.getBootstrap().setManagerFullName(fullName);
        return new ProdBootstrapRunner(properties, userRepository, passwordEncoder);
    }
}
