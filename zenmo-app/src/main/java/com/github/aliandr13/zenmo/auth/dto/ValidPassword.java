package com.github.aliandr13.zenmo.auth.dto;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.nio.charset.StandardCharsets;

/**
 * Rules of a new password: at least 8 characters and at most 72 bytes in UTF-8, the most bcrypt takes (72 Latin
 * letters, 36 Cyrillic ones).
 */
@NotBlank
@Size(min = 8)
@Documented
@Constraint(validatedBy = ValidPassword.MaxBytesValidator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidPassword {

    /** Longest password bcrypt takes, in UTF-8 bytes. */
    int MAX_BYTES = 72;

    /** Message when the password is too long. */
    String message() default "is too long: at most " + MAX_BYTES
            + " bytes (Latin letters take 1, most other letters 2 or more)";

    /** Validation groups. */
    Class<?>[] groups() default {};

    /** Validation payload. */
    Class<? extends Payload>[] payload() default {};

    /**
     * Checks the length in bytes; the other rules are separate constraints.
     */
    class MaxBytesValidator implements ConstraintValidator<ValidPassword, String> {

        @Override
        public boolean isValid(String password, ConstraintValidatorContext context) {
            return password == null || password.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES;
        }
    }
}
