package ru.sfu.stankevich.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Validates that the UTF-8 encoded byte length of a string does not exceed {@link #value()}. */
@Documented
@Constraint(validatedBy = MaxUtf8BytesValidator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface MaxUtf8Bytes {

    int value() default 72;

    String message() default "Value exceeds maximum allowed UTF-8 byte length";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
