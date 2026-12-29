package com.github.aliandr13.zenmo.auth.dto;

/**
 * Public auth settings a client needs before login.
 *
 * @param registrationEnabled  whether new users can register
 * @param passwordResetEnabled whether a forgotten password can be reset; needs email to be on
 */
public record AuthConfigResponse(boolean registrationEnabled, boolean passwordResetEnabled) {
}
