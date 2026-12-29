package com.github.aliandr13.zenmo.auth;

import com.github.aliandr13.zenmo.auth.dto.EmailSettingsResponse;
import com.github.aliandr13.zenmo.common.ConflictException;
import com.github.aliandr13.zenmo.common.NotFoundException;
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
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EmailVerificationServiceTest {

    private static final Instant NOW = Instant.parse("2027-01-10T12:00:00Z");
    private static final UUID USER_ID = UUID.randomUUID();
    private static final String HASH = TokenUtils.hash("token");

    private final AppUserRepository users = mock(AppUserRepository.class);
    private final EmailTokenRepository tokens = mock(EmailTokenRepository.class);
    private final EmailOutbox outbox = mock(EmailOutbox.class);

    @Test
    void settingsTellWhetherTheAddressIsConfirmed() {
        givenUser(null);
        assertThat(service(true).settings(USER_ID))
                .isEqualTo(new EmailSettingsResponse("user@example.com", false, true));

        givenUser(NOW);
        assertThat(service(false).settings(USER_ID))
                .isEqualTo(new EmailSettingsResponse("user@example.com", true, false));
    }

    @Test
    void deletedUserIsNotFound() {
        when(users.findById(USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service(true).settings(USER_ID)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void queuesAnotherLink() {
        givenUser(null);

        service(true).sendVerificationEmail(USER_ID);

        verify(outbox).enqueue(USER_ID, EmailType.VERIFY_EMAIL, Map.of(), null);
    }

    @Test
    void noLinkCanBeRequestedOverTheDailyLimit() {
        givenUser(null);
        when(outbox.waitForLimit(EmailType.VERIFY_EMAIL, 50, Duration.ofDays(1))).thenReturn(Duration.ofHours(2));

        assertThatThrownBy(() -> service(true).sendVerificationEmail(USER_ID))
                .isInstanceOfSatisfying(TooManyAttemptsException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(7200));
        verify(outbox, never()).enqueue(any(), any(), any(), any());
    }

    @Test
    void newUserGetsALinkUnlessOverTheDailyLimit() {
        service(true).queueForNewUser(USER_ID);
        verify(outbox).enqueue(USER_ID, EmailType.VERIFY_EMAIL, Map.of(), null);

        when(outbox.waitForLimit(EmailType.VERIFY_EMAIL, 50, Duration.ofDays(1))).thenReturn(Duration.ofHours(2));
        UUID other = UUID.randomUUID();
        service(true).queueForNewUser(other);
        verify(outbox, never()).enqueue(eq(other), any(), any(), any());
    }

    @Test
    void confirmedUserGetsNoLink() {
        givenUser(NOW);

        service(true).sendVerificationEmail(USER_ID);
        service(false).sendVerificationEmail(USER_ID);

        verifyNoInteractions(outbox);
    }

    @Test
    void noLinkCanBeRequestedWhileEmailIsOff() {
        givenUser(null);

        assertThatThrownBy(() -> service(false).sendVerificationEmail(USER_ID))
                .isInstanceOf(ConflictException.class);
        verifyNoInteractions(outbox);
    }

    @Test
    void confirmsAndDeletesTheConfirmationTokensOfTheUser() {
        when(tokens.findUserId(EmailType.VERIFY_EMAIL, HASH, NOW)).thenReturn(Optional.of(USER_ID));
        when(tokens.delete(HASH)).thenReturn(true);

        service(true).verify("token");

        InOrder order = inOrder(users, tokens);
        order.verify(users).markEmailVerified(USER_ID, NOW); // locks the user first
        order.verify(tokens).delete(HASH);
        order.verify(tokens).deleteByUserIdAndType(USER_ID, EmailType.VERIFY_EMAIL);
    }

    @Test
    void invalidTokenIsRejected() {
        when(tokens.findUserId(EmailType.VERIFY_EMAIL, HASH, NOW)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service(true).verify("token")).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(users);
    }

    @Test
    void tokenUsedByAParallelRequestIsRejected() {
        when(tokens.findUserId(EmailType.VERIFY_EMAIL, HASH, NOW)).thenReturn(Optional.of(USER_ID));
        when(tokens.delete(HASH)).thenReturn(false);

        assertThatThrownBy(() -> service(true).verify("token")).isInstanceOf(IllegalArgumentException.class);
        verify(tokens, never()).deleteByUserIdAndType(any(), any());
    }

    private void givenUser(Instant verifiedAt) {
        when(users.findById(USER_ID)).thenReturn(Optional.of(
                new AppUser(USER_ID, "user@example.com", "hash", NOW, verifiedAt, null)));
    }

    @BeforeEach
    void belowTheDailyLimit() {
        when(outbox.waitForLimit(any(), anyInt(), any())).thenReturn(Duration.ZERO);
    }

    private EmailVerificationService service(boolean emailEnabled) {
        AuthLimitsProperties limits = new AuthLimitsProperties(
                10, Duration.ofMinutes(1), 5, Duration.ofMinutes(15), 5, Duration.ofHours(1),
                10, Duration.ofMinutes(1), 3, Duration.ofHours(1), 5, 10, 50,
                new PasswordResetLimits(10, Duration.ofMinutes(1), 3, Duration.ofHours(1), 5, 10, 40));
        return new EmailVerificationService(users, tokens, outbox,
                new EmailProperties(emailEnabled, "no-reply@example.com", Duration.ofSeconds(10)),
                limits, Clock.fixed(NOW, ZoneOffset.UTC));
    }
}
