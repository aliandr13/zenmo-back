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
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Confirms users' email addresses with a link sent by email.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailVerificationService {

    private static final String INVALID_LINK = "This link is invalid, expired or already used";

    private final AppUserRepository users;
    private final EmailTokenRepository tokens;
    private final EmailOutbox outbox;
    private final EmailProperties emailProperties;
    private final AuthLimitsProperties limits;
    private final Clock clock;

    /**
     * Returns the user's address and whether it is confirmed.
     */
    @Transactional(readOnly = true)
    public EmailSettingsResponse settings(UUID userId) {
        AppUser user = getUser(userId);
        return new EmailSettingsResponse(user.getEmail(), user.getEmailVerifiedAt() != null,
                emailProperties.enabled());
    }

    /**
     * Queues another confirmation link; does nothing when the address is already confirmed.
     *
     * @throws ConflictException        if the API doesn't send email
     * @throws TooManyAttemptsException over the daily limit of all confirmation emails
     */
    @Transactional
    public void sendVerificationEmail(UUID userId) {
        if (getUser(userId).getEmailVerifiedAt() != null) {
            return;
        }
        if (!emailProperties.enabled()) {
            throw new ConflictException("Email is turned off, so no link can be sent");
        }
        Duration wait = waitForDailyLimit();
        if (!wait.isZero()) {
            log.warn("Confirmation link refused: daily limit of all confirmation emails reached");
            throw new TooManyAttemptsException(wait);
        }
        outbox.enqueue(userId, EmailType.VERIFY_EMAIL, Map.of(), null);
    }

    /**
     * Queues the confirmation link of a user who is being registered, in the same transaction. Over the daily limit of
     * all confirmation emails the user is registered without one and can request it later.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void queueForNewUser(UUID userId) {
        if (!waitForDailyLimit().isZero()) {
            log.warn("User {} registered without a confirmation email: daily limit reached", userId);
            return;
        }
        outbox.enqueue(userId, EmailType.VERIFY_EMAIL, Map.of(), null);
    }

    /**
     * Confirms the address of the token's user and deletes all their confirmation tokens. The user's row is locked (by
     * its update) before the tokens, so parallel requests with two links of one user wait instead of deadlocking.
     *
     * @throws IllegalArgumentException if the token is unknown, expired or used
     */
    @Transactional
    public void verify(String token) {
        String hash = TokenUtils.hash(token);
        Instant now = clock.instant();
        UUID userId = tokens.findUserId(EmailType.VERIFY_EMAIL, hash, now)
                .orElseThrow(() -> new IllegalArgumentException(INVALID_LINK));
        users.markEmailVerified(userId, now);
        if (!tokens.delete(hash)) {
            throw new IllegalArgumentException(INVALID_LINK); // used by a parallel request meanwhile
        }
        tokens.deleteByUserIdAndType(userId, EmailType.VERIFY_EMAIL);
    }

    private Duration waitForDailyLimit() {
        return outbox.waitForLimit(EmailType.VERIFY_EMAIL, limits.verificationEmailsPerDay(), Duration.ofDays(1));
    }

    private AppUser getUser(UUID userId) {
        return users.findById(userId).orElseThrow(() -> new NotFoundException("User not found"));
    }
}
