package com.github.aliandr13.zenmo.email;

import com.github.aliandr13.zenmo.user.AppUser;
import java.util.Map;
import java.util.Optional;

/**
 * Builds the emails of one type.
 */
public interface EmailRenderer {

    /**
     * The type this renderer builds.
     */
    EmailType type();

    /**
     * Builds the email. Called on every attempt, just before sending and outside a transaction. A one-time token is
     * created here, and only its hash is stored, so raw tokens never reach the outbox.
     *
     * @return the email, or empty when it isn't needed any more; it is then closed without sending
     */
    Optional<EmailContent> render(AppUser user, Map<String, String> params);
}
