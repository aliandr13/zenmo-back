package com.github.aliandr13.zenmo.auth;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Rate limits of login and registration: at most this many attempts per key in a window.
 *
 * @param loginsPerIp                login attempts from one client IP
 * @param loginsPerIpWindow          window of {@code loginsPerIp}
 * @param failedLoginsPerEmail       wrong passwords for one email, from any IP
 * @param failedLoginsPerEmailWindow window of {@code failedLoginsPerEmail}
 * @param registrationsPerIp         registration attempts from one client IP
 * @param registrationsPerIpWindow   window of {@code registrationsPerIp}
 */
@ConfigurationProperties(prefix = "zenmo.auth-limits")
public record AuthLimitsProperties(
        @DefaultValue("10") int loginsPerIp,
        @DefaultValue("1m") Duration loginsPerIpWindow,
        @DefaultValue("5") int failedLoginsPerEmail,
        @DefaultValue("15m") Duration failedLoginsPerEmailWindow,
        @DefaultValue("5") int registrationsPerIp,
        @DefaultValue("1h") Duration registrationsPerIpWindow
) {
}
