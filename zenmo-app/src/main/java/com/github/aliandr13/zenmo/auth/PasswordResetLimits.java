package com.github.aliandr13.zenmo.auth;

import java.time.Duration;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Rate limits of password resets, {@code zenmo.auth-limits.password-reset.*}.
 *
 * @param perIp                  reset links used from one client IP
 * @param perIpWindow            window of {@code perIp}
 * @param emailsPerAddress       links requested for one email address, registered or not
 * @param emailsPerAddressWindow window of {@code emailsPerAddress}
 * @param emailsPerAddressPerDay links requested for one email address in 24 h
 * @param emailsPerIpPerDay      links requested from one client IP in 24 h, for any address
 * @param emailsPerDay           all password reset emails in 24 h; at least 1. Together with the confirmation emails
 *                               it must stay below the mail provider's quota
 */
public record PasswordResetLimits(
        @DefaultValue("10") int perIp,
        @DefaultValue("1m") Duration perIpWindow,
        @DefaultValue("3") int emailsPerAddress,
        @DefaultValue("1h") Duration emailsPerAddressWindow,
        @DefaultValue("5") int emailsPerAddressPerDay,
        @DefaultValue("10") int emailsPerIpPerDay,
        @DefaultValue("40") int emailsPerDay
) {
}
