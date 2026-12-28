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
 * Renders {@link EmailType#VERIFY_EMAIL}: a link to the web page that confirms the address. Every attempt creates a new
 * token; the older ones stay valid, since an attempt that looked failed may still have delivered its email.
 */
@Component
public class VerificationEmailRenderer implements EmailRenderer {

    static final Duration TOKEN_TTL = Duration.ofHours(24);
    private static final int TOKEN_BYTES = 32;

    private final EmailVerificationTokenRepository tokens;
    private final Clock clock;
    private final String webUrl;

    /**
     * Constructor.
     *
     * @param webUrl address of the web UI, e.g. {@code https://zenmo.fyi}
     */
    public VerificationEmailRenderer(EmailVerificationTokenRepository tokens, Clock clock,
                                     @Value("${zenmo.web-url}") String webUrl) {
        this.tokens = tokens;
        this.clock = clock;
        this.webUrl = webUrl.endsWith("/") ? webUrl.substring(0, webUrl.length() - 1) : webUrl;
    }

    @Override
    public EmailType type() {
        return EmailType.VERIFY_EMAIL;
    }

    @Override
    public Optional<EmailContent> render(AppUser user, Map<String, String> params) {
        if (user.getEmailVerifiedAt() != null) {
            return Optional.empty(); // confirmed with an earlier link while this email was queued
        }
        String token = TokenUtils.randomToken(TOKEN_BYTES);
        Instant now = clock.instant();
        tokens.deleteExpired(user.getId(), now);
        tokens.save(user.getId(), TokenUtils.hash(token), now.plus(TOKEN_TTL), now);

        // In the fragment, not the query: browsers don't send it to the server, so it can't end up in access logs.
        String link = webUrl + "/confirm-email#token=" + token;
        String text =
                """
                Please confirm your email address for Zenmo:

                %s

                The link works once and expires in 24 hours. If you didn't sign up for Zenmo, ignore this email.
                """.formatted(link);
        String html =
                """
                <p>Please confirm your email address for Zenmo:</p>
                <p><a href="%s">Confirm email</a></p>
                <p>The link works once and expires in 24 hours. If you didn't sign up for Zenmo, ignore this email.</p>
                """.formatted(link);
        return Optional.of(new EmailContent("Confirm your email address", text, html));
    }
}
