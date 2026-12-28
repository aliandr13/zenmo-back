package com.github.aliandr13.zenmo.auth;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Rate limits of login, registration and email confirmation: at most this many attempts per key in a window.
 *
 * @param loginsPerIp                login attempts from one client IP
 * @param loginsPerIpWindow          window of {@code loginsPerIp}
 * @param failedLoginsPerEmail       wrong passwords for one email, from any IP
 * @param failedLoginsPerEmailWindow window of {@code failedLoginsPerEmail}
 * @param registrationsPerIp         registration attempts from one client IP
 * @param registrationsPerIpWindow   window of {@code registrationsPerIp}
 * @param emailVerificationsPerIp    confirmation links opened from one client IP
 * @param emailVerificationsPerIpWindow  window of {@code emailVerificationsPerIp}
 * @param verificationEmailsPerUser  confirmation links requested by one user
 * @param verificationEmailsPerUserWindow window of {@code verificationEmailsPerUser}
 */
@ConfigurationProperties(prefix = "zenmo.auth-limits")
public record AuthLimitsProperties(
        @DefaultValue("10") int loginsPerIp,
        @DefaultValue("1m") Duration loginsPerIpWindow,
        @DefaultValue("5") int failedLoginsPerEmail,
        @DefaultValue("15m") Duration failedLoginsPerEmailWindow,
        @DefaultValue("5") int registrationsPerIp,
        @DefaultValue("1h") Duration registrationsPerIpWindow,
        @DefaultValue("10") int emailVerificationsPerIp,
        @DefaultValue("1m") Duration emailVerificationsPerIpWindow,
        @DefaultValue("3") int verificationEmailsPerUser,
        @DefaultValue("1h") Duration verificationEmailsPerUserWindow
) {
}
