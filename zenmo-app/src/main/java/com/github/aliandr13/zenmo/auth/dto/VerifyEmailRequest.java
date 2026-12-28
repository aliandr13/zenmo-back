package com.github.aliandr13.zenmo.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request DTO for confirming an email address with the token from the link.
 */
public record VerifyEmailRequest(@NotBlank @Size(max = 200) String token) {
}
