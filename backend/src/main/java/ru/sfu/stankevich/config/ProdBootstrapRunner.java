package ru.sfu.stankevich.config;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.repository.UserRepository;

/**
 * Создаёт первичного менеджера при запуске (например, в production), если заданы переменные
 * окружения {@code BOOTSTRAP_MANAGER_EMAIL} и {@code BOOTSTRAP_MANAGER_PASSWORD}, и в системе ещё
 * нет ни одного активного менеджера.
 */
@Component
@Order(2)
public class ProdBootstrapRunner implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(ProdBootstrapRunner.class);
    private static final int MIN_PASSWORD_LENGTH = 12;
    private static final int MAX_PASSWORD_UTF8_BYTES = 72;
    private static final int MAX_EMAIL_LENGTH = 255;
    private static final String DEFAULT_FULL_NAME = "Системный администратор";

    private static final Set<String> WEAK_EXACT_PASSWORDS =
            Set.of(
                    "password123",
                    "password1234",
                    "password12345",
                    "admin1234567",
                    "admin12345678",
                    "qwerty123456",
                    "123456789012",
                    "stankevich123");

    private static final List<String> WEAK_PASSWORD_MARKERS =
            List.of("change_me", "change-me", "changeme", "password", "qwerty", "123456");

    private final String managerEmail;
    private final String managerPassword;
    private final String managerFullName;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public ProdBootstrapRunner(
            AppProperties properties,
            UserRepository userRepository,
            PasswordEncoder passwordEncoder) {
        AppProperties.Bootstrap bootstrap = properties.getBootstrap();
        this.managerEmail = bootstrap != null ? bootstrap.getManagerEmail() : "";
        this.managerPassword = bootstrap != null ? bootstrap.getManagerPassword() : "";
        this.managerFullName = bootstrap != null ? bootstrap.getManagerFullName() : "";
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        boolean emailBlank = managerEmail == null || managerEmail.isBlank();
        boolean passwordBlank = managerPassword == null || managerPassword.isBlank();

        if (emailBlank && passwordBlank) {
            return;
        }
        if (emailBlank || passwordBlank) {
            throw new IllegalStateException(
                    "Both BOOTSTRAP_MANAGER_EMAIL and BOOTSTRAP_MANAGER_PASSWORD must be"
                            + " configured together");
        }

        String normalizedEmail = managerEmail.trim().toLowerCase(Locale.ROOT);
        validateEmail(normalizedEmail);
        validatePassword(managerPassword);

        if (!userRepository.findAllByRoleAndActiveTrue(Role.MANAGER).isEmpty()) {
            LOG.info("Active manager already exists; skipping bootstrap manager creation");
            return;
        }

        if (userRepository.existsByEmail(normalizedEmail)) {
            LOG.warn(
                    "Bootstrap manager email {} already exists; skipping bootstrap creation",
                    normalizedEmail);
            return;
        }

        String fullName =
                managerFullName != null && !managerFullName.isBlank()
                        ? managerFullName.trim()
                        : DEFAULT_FULL_NAME;

        User manager = new User();
        manager.setEmail(normalizedEmail);
        manager.setPasswordHash(passwordEncoder.encode(managerPassword));
        manager.setFullName(fullName);
        manager.setRole(Role.MANAGER);
        manager.setActive(true);
        userRepository.save(manager);

        LOG.info("Bootstrapped initial manager account: {}", normalizedEmail);
    }

    private static void validateEmail(String email) {
        int atIndex = email.indexOf('@');
        if (email.length() <= 3
                || email.length() > MAX_EMAIL_LENGTH
                || atIndex <= 0
                || atIndex != email.lastIndexOf('@')
                || atIndex >= email.length() - 1
                || containsWhitespace(email)) {
            throw new IllegalStateException("Invalid BOOTSTRAP_MANAGER_EMAIL");
        }
    }

    private static void validatePassword(String password) {
        int utf8Length = password.getBytes(StandardCharsets.UTF_8).length;
        if (password.length() < MIN_PASSWORD_LENGTH || utf8Length > MAX_PASSWORD_UTF8_BYTES) {
            throw new IllegalStateException(
                    "BOOTSTRAP_MANAGER_PASSWORD must be at least "
                            + MIN_PASSWORD_LENGTH
                            + " characters and at most "
                            + MAX_PASSWORD_UTF8_BYTES
                            + " UTF-8 bytes");
        }
        String lower = password.trim().toLowerCase(Locale.ROOT);
        if (WEAK_EXACT_PASSWORDS.contains(lower)) {
            throw new IllegalStateException(
                    "BOOTSTRAP_MANAGER_PASSWORD must not use a weak or default password");
        }
        for (String marker : WEAK_PASSWORD_MARKERS) {
            if (lower.contains(marker)) {
                throw new IllegalStateException(
                        "BOOTSTRAP_MANAGER_PASSWORD must not use a weak or placeholder password");
            }
        }
    }

    private static boolean containsWhitespace(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isWhitespace(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }
}
