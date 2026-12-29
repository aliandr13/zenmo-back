package com.github.aliandr13.zenmo.auth;

import com.github.aliandr13.zenmo.auth.dto.ResetPasswordRequest;
import com.github.aliandr13.zenmo.common.ConflictException;
import com.github.aliandr13.zenmo.email.EmailOutbox;
import com.github.aliandr13.zenmo.email.EmailProperties;
import com.github.aliandr13.zenmo.email.EmailType;
import com.github.aliandr13.zenmo.user.AppUser;
import com.github.aliandr13.zenmo.user.AppUserRepository;
import com.github.aliandr13.zenmo.utils.TokenUtils;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.security.crypto.password.PasswordEncoder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PasswordResetServiceTest {

    private static final Instant NOW = Instant.parse("2027-01-10T12:00:00Z");
    private static final UUID USER_ID = UUID.randomUUID();
    private static final String EMAIL = "user@example.com";
    private static final String HASH = TokenUtils.hash("token");
    private static final ResetPasswordRequest REQUEST = new ResetPasswordRequest("token", "new-password");

    private final AppUserRepository users = mock(AppUserRepository.class);
    private final PasswordResetTokenRepository tokens = mock(PasswordResetTokenRepository.class);
    private final EmailVerificationTokenRepository verificationTokens = mock(EmailVerificationTokenRepository.class);
    private final RefreshTokenRepository refreshTokens = mock(RefreshTokenRepository.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private final EmailOutbox outbox = mock(EmailOutbox.class);

    @BeforeEach
    void setUp() {
        AppUser user = new AppUser(USER_ID, EMAIL, "hash", NOW, null, null);
        when(users.findByEmail(EMAIL)).thenReturn(Optional.of(user));
        when(users.findById(USER_ID)).thenReturn(Optional.of(user));
        when(outbox.waitForLimit(any(), anyInt(), any())).thenReturn(Duration.ZERO);
        when(passwordEncoder.encode("new-password")).thenReturn("new-hash");
    }

    @Test
    void isEnabledWithEmail() {
        assertThat(service(true).isEnabled()).isTrue();
        assertThat(service(false).isEnabled()).isFalse();
    }

    @Test
    void queuesALinkForARegisteredAddress() {
        service(true).requestReset(" User@Example.com ");

        verify(outbox).enqueue(USER_ID, EmailType.PASSWORD_RESET, Map.of("requestedAt", NOW.toString()), null);
    }

    @Test
    void unknownAddressIsIgnoredSilently() {
        service(true).requestReset("unknown@example.com");

        verify(outbox, never()).enqueue(any(), any(), any(), any());
    }

    @Test
    void refusalsDoNotDependOnTheAddress() {
        assertThatThrownBy(() -> service(false).requestReset(EMAIL)).isInstanceOf(ConflictException.class);

        when(outbox.waitForLimit(EmailType.PASSWORD_RESET, 40, Duration.ofDays(1))).thenReturn(Duration.ofHours(2));
        assertThatThrownBy(() -> service(true).requestReset(EMAIL))
                .isInstanceOfSatisfying(TooManyAttemptsException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(7200));

        verifyNoInteractions(users);
        verify(outbox, never()).enqueue(any(), any(), any(), any());
    }

    @Test
    void setsThePasswordAndDeletesAllTokensOfTheUser() {
        when(tokens.findUserId(HASH, NOW)).thenReturn(Optional.of(USER_ID));
        when(tokens.delete(HASH)).thenReturn(true);

        assertThat(service(true).reset(REQUEST)).isEqualTo(EMAIL);

        InOrder order = inOrder(users, tokens, refreshTokens);
        order.verify(users).resetPassword(USER_ID, "new-hash", NOW); // locks the user first
        order.verify(tokens).delete(HASH);
        order.verify(tokens).deleteByUserId(USER_ID);
        order.verify(refreshTokens).deleteByUserId(USER_ID);
        verify(verificationTokens).deleteByUserId(USER_ID);
    }

    @Test
    void invalidTokenIsRejected() {
        when(tokens.findUserId(HASH, NOW)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service(true).reset(REQUEST)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(users, refreshTokens, passwordEncoder);
    }

    @Test
    void tokenUsedByAParallelRequestIsRejected() {
        when(tokens.findUserId(HASH, NOW)).thenReturn(Optional.of(USER_ID));
        when(tokens.delete(HASH)).thenReturn(false);

        assertThatThrownBy(() -> service(true).reset(REQUEST)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(refreshTokens, verificationTokens);
    }

    private PasswordResetService service(boolean emailEnabled) {
        AuthLimitsProperties limits = new AuthLimitsProperties(
                10, Duration.ofMinutes(1), 5, Duration.ofMinutes(15), 5, Duration.ofHours(1),
                10, Duration.ofMinutes(1), 3, Duration.ofHours(1), 5, 10, 50,
                new PasswordResetLimits(10, Duration.ofMinutes(1), 3, Duration.ofHours(1), 5, 10, 40));
        return new PasswordResetService(users, tokens, verificationTokens, refreshTokens, passwordEncoder, outbox,
                new EmailProperties(emailEnabled, "no-reply@example.com", Duration.ofSeconds(10)),
                limits, Clock.fixed(NOW, ZoneOffset.UTC));
    }
}
