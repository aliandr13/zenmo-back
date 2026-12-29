package com.github.aliandr13.zenmo.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/**
 * Request DTO for registration.
 */
public record RegisterRequest(
        @Email @NotBlank String email,
        @ValidPassword String password
) {
}

