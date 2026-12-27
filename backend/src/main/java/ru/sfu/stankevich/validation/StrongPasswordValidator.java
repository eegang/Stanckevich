package ru.sfu.stankevich.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

public class StrongPasswordValidator implements ConstraintValidator<StrongPassword, String> {

    public static final int MIN_LENGTH = 12;
    public static final int MAX_UTF8_BYTES = 72;

    private static final Set<String> WEAK_EXACT_PASSWORDS =
            Set.of(
                    "password123",
                    "password1234",
                    "password12345",
                    "admin1234567",
                    "admin12345678",
                    "qwerty123456",
                    "123456789012",
                    "stankevich123",
                    "letmein12345",
                    "welcome12345");

    private static final List<String> WEAK_PASSWORD_MARKERS =
            List.of(
                    "change_me",
                    "change-me",
                    "changeme",
                    "password",
                    "qwerty",
                    "123456",
                    "admin123");

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null) {
            return true;
        }
        Optional<String> error = validate(value);
        if (error.isEmpty()) {
            return true;
        }
        if (context != null) {
            context.disableDefaultConstraintViolation();
            context.buildConstraintViolationWithTemplate(error.get()).addConstraintViolation();
        }
        return false;
    }

    /**
     * Validates a password against the uniform policy.
     *
     * @param password candidate password
     * @return empty if valid, otherwise a human-readable violation reason
     */
    public static Optional<String> validate(String password) {
        if (password == null || password.isEmpty()) {
            return Optional.of("Password is required");
        }
        if (!password.equals(password.trim())) {
            return Optional.of("Password must not have leading or trailing spaces");
        }
        if (password.length() < MIN_LENGTH) {
            return Optional.of("Password must be at least " + MIN_LENGTH + " characters long");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_UTF8_BYTES) {
            return Optional.of("Password must not exceed " + MAX_UTF8_BYTES + " UTF-8 bytes");
        }

        boolean hasUpper = false;
        boolean hasLower = false;
        boolean hasDigit = false;
        boolean hasSymbol = false;
        for (int i = 0; i < password.length(); i++) {
            char ch = password.charAt(i);
            if (Character.isUpperCase(ch)) {
                hasUpper = true;
            } else if (Character.isLowerCase(ch)) {
                hasLower = true;
            } else if (Character.isDigit(ch)) {
                hasDigit = true;
            } else if (!Character.isWhitespace(ch)) {
                hasSymbol = true;
            }
        }
        int classes =
                (hasUpper ? 1 : 0) + (hasLower ? 1 : 0) + (hasDigit ? 1 : 0) + (hasSymbol ? 1 : 0);
        if (classes < 3) {
            return Optional.of(
                    "Password must include at least 3 of: uppercase, lowercase, digit, symbol");
        }

        String lower = password.toLowerCase(Locale.ROOT);
        if (WEAK_EXACT_PASSWORDS.contains(lower)) {
            return Optional.of("Password must not use a weak or common password");
        }
        for (String marker : WEAK_PASSWORD_MARKERS) {
            if (lower.contains(marker)) {
                return Optional.of("Password must not use a weak or placeholder password");
            }
        }
        return Optional.empty();
    }
}
