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
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Confirms users' email addresses with a link sent by email.
 */
@Service
@RequiredArgsConstructor
public class EmailVerificationService {

    private static final String INVALID_LINK = "This link is invalid, expired or already used";

    private final AppUserRepository users;
    private final EmailVerificationTokenRepository tokens;
    private final EmailOutbox outbox;
    private final EmailProperties emailProperties;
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
     * @throws ConflictException if the API doesn't send email
     */
    @Transactional
    public void sendVerificationEmail(UUID userId) {
        if (getUser(userId).getEmailVerifiedAt() != null) {
            return;
        }
        if (!emailProperties.enabled()) {
            throw new ConflictException("Email is turned off, so no link can be sent");
        }
        outbox.enqueue(userId, EmailType.VERIFY_EMAIL, Map.of(), null);
    }

    /**
     * Confirms the address of the token's user and deletes all their tokens. The user's row is locked (by its update)
     * before the tokens, so parallel requests with two links of one user wait instead of deadlocking.
     *
     * @throws IllegalArgumentException if the token is unknown, expired or used
     */
    @Transactional
    public void verify(String token) {
        String hash = TokenUtils.hash(token);
        Instant now = clock.instant();
        UUID userId = tokens.findUserId(hash, now).orElseThrow(() -> new IllegalArgumentException(INVALID_LINK));
        users.markEmailVerified(userId, now);
        if (!tokens.delete(hash)) {
            throw new IllegalArgumentException(INVALID_LINK); // used by a parallel request meanwhile
        }
        tokens.deleteByUserId(userId);
    }

    private AppUser getUser(UUID userId) {
        return users.findById(userId).orElseThrow(() -> new NotFoundException("User not found"));
    }
}
