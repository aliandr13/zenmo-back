package com.github.aliandr13.zenmo.auth;

import com.github.aliandr13.zenmo.email.EmailContent;
import com.github.aliandr13.zenmo.email.EmailRenderer;
import com.github.aliandr13.zenmo.email.EmailType;
import com.github.aliandr13.zenmo.user.AppUser;
import com.github.aliandr13.zenmo.utils.TokenUtils;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Renders {@link EmailType#PASSWORD_RESET}: a link to the web page that sets a new password. Like
 * {@link VerificationEmailRenderer}, every attempt creates a new token and the older ones stay valid.
 */
@Component
public class PasswordResetEmailRenderer implements EmailRenderer {

    static final Duration TOKEN_TTL = Duration.ofMinutes(30);
    /** After a mail outage an older request is dropped: a reset link hours later would only alarm the user. */
    static final Duration MAX_REQUEST_AGE = Duration.ofHours(1);
    private static final String REQUESTED_AT = "requestedAt";
    private static final int TOKEN_BYTES = 32;

    private final EmailTokenRepository tokens;
    private final Clock clock;
    private final String webUrl;

    /**
     * Constructor.
     *
     * @param webUrl address of the web UI, e.g. {@code https://zenmo.fyi}
     */
    public PasswordResetEmailRenderer(EmailTokenRepository tokens, Clock clock,
                                      @Value("${zenmo.web-url}") String webUrl) {
        this.tokens = tokens;
        this.clock = clock;
        this.webUrl = webUrl.endsWith("/") ? webUrl.substring(0, webUrl.length() - 1) : webUrl;
    }

    /**
     * Parameters of an email requested at the given time.
     */
    static Map<String, String> params(Instant requestedAt) {
        return Map.of(REQUESTED_AT, requestedAt.toString());
    }

    @Override
    public EmailType type() {
        return EmailType.PASSWORD_RESET;
    }

    @Override
    public Optional<EmailContent> render(AppUser user, Map<String, String> params) {
        Instant now = clock.instant();
        if (Instant.parse(params.get(REQUESTED_AT)).plus(MAX_REQUEST_AGE).isBefore(now)) {
            return Optional.empty();
        }
        String token = TokenUtils.randomToken(TOKEN_BYTES);
        tokens.deleteExpired(user.getId(), now);
        tokens.save(user.getId(), EmailType.PASSWORD_RESET, TokenUtils.hash(token), now.plus(TOKEN_TTL), now);

        // In the fragment, not the query: browsers don't send it to the server, so it can't end up in access logs.
        String link = webUrl + "/reset-password#token=" + token;
        String text =
                """
                Someone asked to reset the password of your Zenmo account. To set a new one, open this link:

                %s

                The link works once and expires in 30 minutes. If it wasn't you, ignore this email: your password stays
                the same.
                """.formatted(link);
        String html =
                """
                <p>Someone asked to reset the password of your Zenmo account.</p>
                <p><a href="%s">Set a new password</a></p>
                <p>The link works once and expires in 30 minutes. If it wasn't you, ignore this email: your password
                stays the same.</p>
                """.formatted(link);
        return Optional.of(new EmailContent("Reset your password", text, html));
    }
}
