package com.github.aliandr13.zenmo.auth;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Rate limits of login, registration, email confirmation and password reset: at most this many attempts per key in a
 * window.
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
 * @param verificationEmailsPerUserPerDay confirmation links requested by one user in 24 h
 * @param verificationEmailsPerIpPerDay   confirmation links requested from one client IP in 24 h, by any user
 * @param verificationEmailsPerDay        all confirmation emails in 24 h, including those of registrations; at least 1.
 *                                        Keeps abuse from using up the mail provider's quota
 * @param passwordReset                   limits of password resets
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
        @DefaultValue("1h") Duration verificationEmailsPerUserWindow,
        @DefaultValue("5") int verificationEmailsPerUserPerDay,
        @DefaultValue("10") int verificationEmailsPerIpPerDay,
        @DefaultValue("50") int verificationEmailsPerDay,
        @DefaultValue PasswordResetLimits passwordReset
) {
}
