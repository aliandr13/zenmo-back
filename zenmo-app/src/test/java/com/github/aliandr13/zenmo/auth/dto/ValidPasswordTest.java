package com.github.aliandr13.zenmo.auth.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;

class ValidPasswordTest {

    @ParameterizedTest
    @ValueSource(ints = {8, 72})
    void acceptsUpTo72Bytes(int length) {
        assertThat(violations("a".repeat(length))).isEmpty();
    }

    @Test
    void countsBytesNotCharacters() {
        assertThat(violations("ж".repeat(36))).isEmpty();
        assertThat(violations("ж".repeat(37))).singleElement().asString().contains("at most 72 bytes");
        assertThat(violations("a".repeat(73))).hasSize(1);
    }

    @Test
    void rejectsShortBlankAndMissingPasswords() {
        assertThat(violations("a".repeat(7))).hasSize(1);
        assertThat(violations(" ".repeat(8))).hasSize(1);
        assertThat(violations(null)).hasSize(1);
    }

    /** Messages for this password; the same for registration and reset. */
    private static List<String> violations(String password) {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();
            List<String> register = validator.validate(new RegisterRequest("user@example.com", password)).stream()
                    .map(ConstraintViolation::getMessage).sorted().toList();
            List<String> reset = validator.validate(new ResetPasswordRequest("token", password)).stream()
                    .map(ConstraintViolation::getMessage).sorted().toList();
            assertThat(reset).isEqualTo(register);
            return register;
        }
    }
}
