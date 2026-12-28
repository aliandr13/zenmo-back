package com.github.aliandr13.zenmo.auth.dto;

/**
 * Public auth settings a client needs before login.
 *
 * @param registrationEnabled whether new users can register
 */
public record AuthConfigResponse(boolean registrationEnabled) {
}
