package com.github.aliandr13.zenmo.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/**
 * Request DTO for a password reset link.
 */
public record ForgotPasswordRequest(@Email @NotBlank String email) {
}
