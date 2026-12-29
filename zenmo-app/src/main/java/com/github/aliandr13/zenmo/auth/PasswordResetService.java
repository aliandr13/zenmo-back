package com.github.aliandr13.zenmo.auth;

import com.github.aliandr13.zenmo.auth.dto.ResetPasswordRequest;
import com.github.aliandr13.zenmo.common.ConflictException;
import com.github.aliandr13.zenmo.common.NotFoundException;
import com.github.aliandr13.zenmo.email.EmailOutbox;
import com.github.aliandr13.zenmo.email.EmailProperties;
import com.github.aliandr13.zenmo.email.EmailType;
import com.github.aliandr13.zenmo.user.AppUserRepository;
import com.github.aliandr13.zenmo.utils.StringUtils;
import com.github.aliandr13.zenmo.utils.TokenUtils;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Resets forgotten passwords with a link sent by email.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PasswordResetService {

    private static final String INVALID_LINK = "This link is invalid, expired or already used";

    private final AppUserRepository users;
    private final EmailTokenRepository tokens;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordEncoder passwordEncoder;
    private final EmailOutbox outbox;
    private final EmailProperties emailProperties;
    private final AuthLimitsProperties limits;
    private final Clock clock;

    /**
     * Whether a link can be requested: only while the API sends email.
     */
    public boolean isEnabled() {
        return emailProperties.enabled();
    }

    /**
     * Queues a reset link if the address belongs to a user. The caller can't tell whether it does: everything that can
     * fail is checked before the user is looked up.
     *
     * @throws ConflictException        if the API doesn't send email
     * @throws TooManyAttemptsException over the daily limit of all password reset emails
     */
    @Transactional
    public void requestReset(String email) {
        if (!isEnabled()) {
            throw new ConflictException("Email is turned off, so no link can be sent");
        }
        Duration wait = outbox.waitForLimit(
                EmailType.PASSWORD_RESET, limits.passwordReset().emailsPerDay(), Duration.ofDays(1));
        if (!wait.isZero()) {
            log.warn("Password reset link refused: daily limit of all password reset emails reached");
            throw new TooManyAttemptsException(wait);
        }
        users.findByEmail(StringUtils.normalize(email)).ifPresent(user -> outbox.enqueue(user.getId(),
                EmailType.PASSWORD_RESET, PasswordResetEmailRenderer.params(clock.instant()), null));
    }

    /**
     * Sets a new password and logs the user out everywhere. The link was sent to the user's address, so this confirms
     * it too. The user's row is locked (by its update) before the tokens: parallel resets wait instead of deadlocking,
     * and so do logins and refreshes ({@link AuthService}), which can't save a session of the old password afterwards.
     *
     * @return the user's email address
     * @throws IllegalArgumentException if the token is unknown, expired or used
     */
    @Transactional
    public String reset(ResetPasswordRequest request) {
        String hash = TokenUtils.hash(request.token());
        Instant now = clock.instant();
        UUID userId = tokens.findUserId(EmailType.PASSWORD_RESET, hash, now)
                .orElseThrow(() -> new IllegalArgumentException(INVALID_LINK));
        users.resetPassword(userId, passwordEncoder.encode(request.newPassword()), now);
        if (!tokens.delete(hash)) {
            throw new IllegalArgumentException(INVALID_LINK); // used by a parallel request meanwhile
        }
        tokens.deleteByUserId(userId); // of both types: the address is confirmed too
        outbox.skipPending(userId, EmailType.PASSWORD_RESET); // sending one would create a new link
        refreshTokens.deleteByUserId(userId);
        log.info("Password of user {} reset", userId);
        return users.findById(userId).orElseThrow(() -> new NotFoundException("User not found")).getEmail();
    }
}
