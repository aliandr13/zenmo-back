package com.github.aliandr13.zenmo.auth;

import com.github.aliandr13.zenmo.common.ConflictException;
import com.github.aliandr13.zenmo.utils.StringUtils;
import com.github.benmanes.caffeine.cache.Ticker;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Component;

/**
 * Decides whether a login, registration or email confirmation may run: the registration flag and the rate limits
 * (#61). The counters are in memory, so they are per API instance and a restart resets them. Rejected attempts are
 * logged with the client IP.
 */
@Slf4j
@Component
public class AuthGate {

    private static final Duration DAY = Duration.ofDays(1);
    private static final String VERIFICATION_EMAIL = "Confirmation link";

    private final boolean registrationEnabled;
    private final AttemptLimiter loginsByIp;
    private final AttemptLimiter failedLoginsByEmail;
    private final AttemptLimiter registrationsByIp;
    private final AttemptLimiter emailVerificationsByIp;
    private final AttemptLimiter verificationEmailsByUser;
    private final AttemptLimiter dailyVerificationEmailsByUser;
    private final AttemptLimiter dailyVerificationEmailsByIp;

    /**
     * Constructor.
     */
    @Autowired
    public AuthGate(@Value("${zenmo.registration-enabled:true}") boolean registrationEnabled,
                    AuthLimitsProperties limits) {
        this(registrationEnabled, limits, Ticker.systemTicker());
    }

    AuthGate(boolean registrationEnabled, AuthLimitsProperties limits, Ticker ticker) {
        this.registrationEnabled = registrationEnabled;
        this.loginsByIp = new AttemptLimiter(limits.loginsPerIp(), limits.loginsPerIpWindow(), ticker);
        this.failedLoginsByEmail = new AttemptLimiter(
                limits.failedLoginsPerEmail(), limits.failedLoginsPerEmailWindow(), ticker);
        this.registrationsByIp = new AttemptLimiter(
                limits.registrationsPerIp(), limits.registrationsPerIpWindow(), ticker);
        this.emailVerificationsByIp = new AttemptLimiter(
                limits.emailVerificationsPerIp(), limits.emailVerificationsPerIpWindow(), ticker);
        this.verificationEmailsByUser = new AttemptLimiter(
                limits.verificationEmailsPerUser(), limits.verificationEmailsPerUserWindow(), ticker);
        this.dailyVerificationEmailsByUser = new AttemptLimiter(
                limits.verificationEmailsPerUserPerDay(), DAY, ticker);
        this.dailyVerificationEmailsByIp = new AttemptLimiter(limits.verificationEmailsPerIpPerDay(), DAY, ticker);
    }

    /**
     * Whether new users can register.
     */
    public boolean isRegistrationEnabled() {
        return registrationEnabled;
    }

    /**
     * Runs a registration, unless registration is closed or the client is over its limit.
     */
    <T> T register(ClientIp client, Supplier<T> registration) {
        if (!registrationEnabled) {
            log.warn("Registration from {} rejected: registration is closed", client.address());
            throw new RegistrationClosedException();
        }
        acquire(registrationsByIp, client.limitKey(), "Registration", "IP", client);
        try {
            return registration.get();
        } catch (ConflictException e) {
            log.warn("Registration from {} rejected: {}", client.address(), e.getMessage());
            throw e;
        }
    }

    /**
     * Runs a login, unless the client or the email is over its limit. The email's attempt is taken before the password
     * check, so parallel guesses can't pass the limit together; it stays taken only when the credentials are wrong.
     */
    <T> T login(String email, ClientIp client, Supplier<T> login) {
        acquire(loginsByIp, client.limitKey(), "Login", "IP", client);
        String emailKey = StringUtils.normalize(email);
        acquire(failedLoginsByEmail, emailKey, "Login", "email", client);
        T result;
        try {
            result = login.get();
        } catch (BadCredentialsException e) {
            log.warn("Login from {} rejected: invalid credentials", client.address());
            throw e;
        } catch (RuntimeException e) {
            failedLoginsByEmail.release(emailKey);
            throw e;
        }
        failedLoginsByEmail.reset(emailKey);
        return result;
    }

    /**
     * Confirms an email address, unless the client is over its limit.
     */
    void verifyEmail(ClientIp client, Runnable verification) {
        acquire(emailVerificationsByIp, client.limitKey(), "Email confirmation", "IP", client);
        verification.run();
    }

    /**
     * Sends a user another confirmation link, unless they or the client are over a limit: the address is not proven to
     * be theirs, so this must not be a way to flood it. A request that fails or is refused doesn't count.
     */
    void sendVerificationEmail(UUID userId, ClientIp client, Runnable sending) {
        String user = userId.toString();
        String ip = client.limitKey();
        List<Runnable> undo = new ArrayList<>();
        try {
            acquire(verificationEmailsByUser, user, VERIFICATION_EMAIL, "user", client);
            undo.add(() -> verificationEmailsByUser.release(user));
            acquire(dailyVerificationEmailsByUser, user, VERIFICATION_EMAIL, "user", client);
            undo.add(() -> dailyVerificationEmailsByUser.release(user));
            acquire(dailyVerificationEmailsByIp, ip, VERIFICATION_EMAIL, "IP", client);
            undo.add(() -> dailyVerificationEmailsByIp.release(ip));
            sending.run();
        } catch (RuntimeException e) {
            undo.forEach(Runnable::run);
            throw e;
        }
    }

    private static void acquire(AttemptLimiter limiter, String key, String action, String limitedBy, ClientIp client) {
        Duration retryAfter = limiter.tryAcquire(key);
        if (!retryAfter.isZero()) {
            log.warn("{} from {} rejected: too many attempts for this {}", action, client.address(), limitedBy);
            throw new TooManyAttemptsException(retryAfter);
        }
    }
}
