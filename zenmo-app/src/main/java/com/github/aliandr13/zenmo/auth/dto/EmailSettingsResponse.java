package com.github.aliandr13.zenmo.auth.dto;

/**
 * The user's email address.
 *
 * @param email         address
 * @param emailVerified whether the user has confirmed it
 * @param emailEnabled  whether the API sends email; if not, a confirmation link can't be requested
 */
public record EmailSettingsResponse(String email, boolean emailVerified, boolean emailEnabled) {
}
