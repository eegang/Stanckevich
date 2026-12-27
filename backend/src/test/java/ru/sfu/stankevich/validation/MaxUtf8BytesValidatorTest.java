package ru.sfu.stankevich.validation;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.Set;
import org.junit.jupiter.api.Test;
import ru.sfu.stankevich.web.dto.LoginRequest;
import ru.sfu.stankevich.web.dto.RegisterRequest;

class MaxUtf8BytesValidatorTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void enforces72Utf8ByteLimitOnAsciiAndCyrillicPasswords() {
        // 72 ASCII bytes -> valid
        assertThat(validator.validate(new LoginRequest("a@b.ru", "a".repeat(72)))).isEmpty();
        // 73 ASCII bytes -> invalid
        assertThat(validator.validate(new LoginRequest("a@b.ru", "a".repeat(73)))).isNotEmpty();

        // 36 Cyrillic chars = 72 UTF-8 bytes with 3 char classes -> valid
        String validCyrillic = "Ж".repeat(34) + "я1";
        assertThat(
                        validator.validate(
                                new RegisterRequest("a@b.ru", validCyrillic, "Иван", null, null)))
                .isEmpty();

        // 37 Cyrillic chars = 74 UTF-8 bytes -> invalid even though UTF-16 length is 37 <= 72
        Set<ConstraintViolation<RegisterRequest>> violations =
                validator.validate(
                        new RegisterRequest("a@b.ru", "Ж".repeat(37), "Иван Иванов", null, null));
        assertThat(violations)
                .anySatisfy(
                        v ->
                                assertThat(v.getMessage())
                                        .isEqualTo("Password must not exceed 72 UTF-8 bytes"));
    }
}
