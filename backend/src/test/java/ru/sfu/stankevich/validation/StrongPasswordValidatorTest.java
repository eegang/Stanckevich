package ru.sfu.stankevich.validation;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.Set;
import org.junit.jupiter.api.Test;
import ru.sfu.stankevich.web.dto.ChangePasswordRequest;
import ru.sfu.stankevich.web.dto.RegisterRequest;

class StrongPasswordValidatorTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void acceptsStrongPasswordsAndDemoPassword() {
        assertThat(StrongPasswordValidator.validate("Stankevich2026!")).isEmpty();
        assertThat(StrongPasswordValidator.validate("StrongMgr#2026!Secret")).isEmpty();
        // 3 classes (upper, lower, digit) >= 12 chars
        assertThat(StrongPasswordValidator.validate("ValidPass2026")).isEmpty();
        assertThat(
                        validator.validate(
                                new RegisterRequest(
                                        "a@b.ru", "Stankevich2026!", "Иван Иванов", null, null)))
                .isEmpty();
        assertThat(validator.validate(new ChangePasswordRequest("OldPass2025!", "NewStrong2026!")))
                .isEmpty();
    }

    @Test
    void rejectsShortWeakWhitespaceMissingClassesAndUtf8Overflow() {
        assertThat(StrongPasswordValidator.validate("Short1!a")).isPresent();
        assertThat(StrongPasswordValidator.validate(" Stankevich2026!")).isPresent();
        assertThat(StrongPasswordValidator.validate("Stankevich2026! ")).isPresent();
        assertThat(StrongPasswordValidator.validate("onlylowercasechars")).isPresent();
        assertThat(StrongPasswordValidator.validate("alllowercase123")).isPresent();
        assertThat(StrongPasswordValidator.validate("password1234")).isPresent();
        assertThat(StrongPasswordValidator.validate("MyPassword2026!")).isPresent();
        assertThat(StrongPasswordValidator.validate("Change_me2026!")).isPresent();
        assertThat(StrongPasswordValidator.validate("Admin12345678!")).isPresent();
        // 37 Cyrillic chars = 74 UTF-8 bytes (> 72)
        assertThat(StrongPasswordValidator.validate("Ж".repeat(37))).isPresent();

        Set<ConstraintViolation<RegisterRequest>> violations =
                validator.validate(
                        new RegisterRequest("a@b.ru", "weak", "Иван Иванов", null, null));
        assertThat(violations).isNotEmpty();
    }
}
