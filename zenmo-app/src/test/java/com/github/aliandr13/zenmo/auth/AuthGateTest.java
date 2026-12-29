package com.github.aliandr13.zenmo.auth;

import com.github.aliandr13.zenmo.common.ConflictException;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

class AuthGateTest {

    private static final String EMAIL = "user@example.com";
    private static final Supplier<String> OK = () -> "ok";
    private static final Supplier<String> WRONG_PASSWORD = () -> {
        throw new BadCredentialsException("bad");
    };
    private static final Supplier<String> NOT_REACHED = () -> fail("must not run");

    private final AtomicLong now = new AtomicLong();
    /** 4 logins a minute per IP, 2 failures in 15 minutes per email, 2 registrations an hour per IP. */
    private final AuthLimitsProperties limits = new AuthLimitsProperties(
            4, Duration.ofMinutes(1), 2, Duration.ofMinutes(15), 2, Duration.ofHours(1),
            2, Duration.ofMinutes(1), 2, Duration.ofHours(1), 3, 4, 50,
            new PasswordResetLimits(2, Duration.ofMinutes(1), 2, Duration.ofHours(1), 3, 4, 40));
    private final AuthGate gate = new AuthGate(true, limits, now::get);

    @Test
    void closedRegistrationDoesNotRun() {
        AuthGate closed = new AuthGate(false, limits, now::get);

        assertThat(closed.isRegistrationEnabled()).isFalse();
        assertThatThrownBy(() -> closed.register(ip(1), NOT_REACHED))
                .isInstanceOf(RegistrationClosedException.class);
    }

    @Test
    void limitsRegistrationsPerIpIncludingTakenEmails() {
        assertThat(gate.isRegistrationEnabled()).isTrue();
        assertThat(gate.register(ip(1), OK)).isEqualTo("ok");
        assertThatThrownBy(() -> gate.register(ip(1), () -> {
            throw new ConflictException("taken", null);
        })).isInstanceOf(ConflictException.class);

        assertThatThrownBy(() -> gate.register(ip(1), NOT_REACHED))
                .isInstanceOfSatisfying(TooManyAttemptsException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(3600));
        assertThat(gate.register(ip(2), OK)).isEqualTo("ok");
    }

    @Test
    void limitsLoginsPerIpUntilTheWindowEnds() {
        for (int i = 0; i < 4; i++) {
            gate.login("user" + i + "@example.com", ip(1), OK);
        }

        assertThatThrownBy(() -> gate.login(EMAIL, ip(1), NOT_REACHED))
                .isInstanceOf(TooManyAttemptsException.class);
        now.addAndGet(Duration.ofMinutes(1).toNanos());
        assertThat(gate.login(EMAIL, ip(1), OK)).isEqualTo("ok");
    }

    @Test
    void limitsFailedLoginsPerEmailAcrossIpsAndSpellings() {
        failLogin(EMAIL, ip(1));
        failLogin(" User@Example.com ", ip(2));

        assertThatThrownBy(() -> gate.login(EMAIL, ip(3), NOT_REACHED))
                .isInstanceOfSatisfying(TooManyAttemptsException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(900));
        assertThat(gate.login("other@example.com", ip(3), OK)).isEqualTo("ok");
    }

    @Test
    void successfulLoginClearsTheFailures() {
        failLogin(EMAIL, ip(1));
        gate.login(EMAIL, ip(1), OK);
        failLogin(EMAIL, ip(2));

        assertThat(gate.login(EMAIL, ip(2), OK)).isEqualTo("ok");
    }

    @Test
    void otherErrorsDoNotCountAsFailedLogins() {
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> gate.login(EMAIL, ip(1), () -> {
                throw new IllegalStateException("DB down");
            })).isInstanceOf(IllegalStateException.class);
        }

        assertThat(gate.login(EMAIL, ip(1), OK)).isEqualTo("ok");
    }

    @Test
    void limitsConfirmationLinksPerUserWithoutCountingFailures() {
        UUID user = UUID.randomUUID();
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> gate.sendVerificationEmail(user, ip(1), () -> {
                throw new ConflictException("off", null);
            })).isInstanceOf(ConflictException.class);
        }
        AtomicInteger sent = new AtomicInteger();
        gate.sendVerificationEmail(user, ip(1), sent::incrementAndGet);
        gate.sendVerificationEmail(user, ip(2), sent::incrementAndGet);

        assertThatThrownBy(() -> gate.sendVerificationEmail(user, ip(3), sent::incrementAndGet))
                .isInstanceOf(TooManyAttemptsException.class);
        gate.sendVerificationEmail(UUID.randomUUID(), ip(1), sent::incrementAndGet);
        assertThat(sent).hasValue(3);
    }

    @Test
    void limitsConfirmationLinksPerUserAndDay() {
        UUID user = UUID.randomUUID();
        AtomicInteger sent = new AtomicInteger();
        gate.sendVerificationEmail(user, ip(1), sent::incrementAndGet);
        gate.sendVerificationEmail(user, ip(2), sent::incrementAndGet);
        now.addAndGet(Duration.ofHours(1).toNanos());
        gate.sendVerificationEmail(user, ip(3), sent::incrementAndGet);

        for (int i = 0; i < 3; i++) { // refused requests don't use up the hourly limit
            assertThatThrownBy(() -> gate.sendVerificationEmail(user, ip(4), sent::incrementAndGet))
                    .isInstanceOfSatisfying(TooManyAttemptsException.class,
                            e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(23 * 3600))
                    .hasMessageEndingWith("in 23 hours.");
        }

        now.addAndGet(Duration.ofHours(23).toNanos());
        gate.sendVerificationEmail(user, ip(4), sent::incrementAndGet);
        assertThat(sent).hasValue(4);
    }

    @Test
    void limitsConfirmationLinksPerIpAndDayAcrossUsers() {
        AtomicInteger sent = new AtomicInteger();
        assertThatThrownBy(() -> gate.sendVerificationEmail(UUID.randomUUID(), ip(1), () -> {
            throw new ConflictException("off");
        })).isInstanceOf(ConflictException.class);
        for (int i = 0; i < 4; i++) {
            gate.sendVerificationEmail(UUID.randomUUID(), ip(1), sent::incrementAndGet);
        }
        UUID user = UUID.randomUUID();

        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> gate.sendVerificationEmail(user, ip(1), sent::incrementAndGet))
                    .isInstanceOfSatisfying(TooManyAttemptsException.class,
                            e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(24 * 3600));
        }

        gate.sendVerificationEmail(user, ip(2), sent::incrementAndGet); // the refused ones don't count for the user
        assertThat(sent).hasValue(5);
    }

    @Test
    void limitsEmailConfirmationsPerIpIncludingFailures() {
        AtomicInteger confirmed = new AtomicInteger();
        gate.verifyEmail(ip(1), confirmed::incrementAndGet);
        assertThatThrownBy(() -> gate.verifyEmail(ip(1), () -> {
            throw new IllegalArgumentException("invalid");
        })).isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> gate.verifyEmail(ip(1), confirmed::incrementAndGet))
                .isInstanceOf(TooManyAttemptsException.class);
        assertThat(confirmed).hasValue(1);
    }

    @Test
    void limitsResetLinksPerAddressAcrossIpsAndSpellings() {
        AtomicInteger sent = new AtomicInteger();
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> gate.requestPasswordReset(EMAIL, ip(1), () -> {
                throw new ConflictException("off");
            })).isInstanceOf(ConflictException.class); // doesn't count
        }
        gate.requestPasswordReset(EMAIL, ip(1), sent::incrementAndGet);
        gate.requestPasswordReset(" User@Example.com ", ip(2), sent::incrementAndGet);

        assertThatThrownBy(() -> gate.requestPasswordReset(EMAIL, ip(3), sent::incrementAndGet))
                .isInstanceOfSatisfying(TooManyAttemptsException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(3600));
        gate.requestPasswordReset("other@example.com", ip(3), sent::incrementAndGet);
        assertThat(sent).hasValue(3);
    }

    @Test
    void limitsResetLinksPerAddressAndDay() {
        AtomicInteger sent = new AtomicInteger();
        gate.requestPasswordReset(EMAIL, ip(1), sent::incrementAndGet);
        gate.requestPasswordReset(EMAIL, ip(1), sent::incrementAndGet);
        now.addAndGet(Duration.ofHours(1).toNanos());
        gate.requestPasswordReset(EMAIL, ip(1), sent::incrementAndGet);

        assertThatThrownBy(() -> gate.requestPasswordReset(EMAIL, ip(2), sent::incrementAndGet))
                .isInstanceOfSatisfying(TooManyAttemptsException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(23 * 3600));
        assertThat(sent).hasValue(3);
    }

    @Test
    void limitsResetLinksPerIpAndDayAcrossAddresses() {
        AtomicInteger sent = new AtomicInteger();
        for (int i = 0; i < 4; i++) {
            gate.requestPasswordReset("user" + i + "@example.com", ip(1), sent::incrementAndGet);
        }

        assertThatThrownBy(() -> gate.requestPasswordReset(EMAIL, ip(1), sent::incrementAndGet))
                .isInstanceOfSatisfying(TooManyAttemptsException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(24 * 3600));
        gate.requestPasswordReset(EMAIL, ip(2), sent::incrementAndGet);
        assertThat(sent).hasValue(5);
    }

    @Test
    void passwordResetUnblocksTheLogin() {
        failLogin(EMAIL, ip(1));
        failLogin(EMAIL, ip(1));
        assertThatThrownBy(() -> gate.login(EMAIL, ip(2), NOT_REACHED)).isInstanceOf(TooManyAttemptsException.class);

        gate.resetPassword(ip(1), () -> EMAIL);

        assertThat(gate.login(EMAIL, ip(2), OK)).isEqualTo("ok");
    }

    @Test
    void limitsPasswordResetsPerIpIncludingFailures() {
        gate.resetPassword(ip(1), () -> EMAIL);
        assertThatThrownBy(() -> gate.resetPassword(ip(1), () -> {
            throw new IllegalArgumentException("invalid");
        })).isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> gate.resetPassword(ip(1), NOT_REACHED))
                .isInstanceOf(TooManyAttemptsException.class);
        gate.resetPassword(ip(2), () -> EMAIL);
    }

    private void failLogin(String email, ClientIp ip) {
        assertThatThrownBy(() -> gate.login(email, ip, WRONG_PASSWORD)).isInstanceOf(BadCredentialsException.class);
    }

    private static ClientIp ip(int last) {
        String address = "203.0.113." + last;
        return new ClientIp(address, address);
    }
}
