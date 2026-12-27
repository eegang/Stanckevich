package ru.sfu.stankevich.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Validates that a password meets the uniform Stankevich policy: 12+ characters, &lt;= 72 UTF-8
 * bytes, no leading/trailing whitespace, at least 3 character classes (uppercase, lowercase, digit,
 * symbol), and not a common/placeholder password.
 */
@Documented
@Constraint(validatedBy = StrongPasswordValidator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface StrongPassword {

    String message() default
            "Password must be at least 12 characters, at most 72 UTF-8 bytes, contain at least 3"
                    + " character classes, and not be a common or weak password";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
