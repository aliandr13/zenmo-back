package com.github.aliandr13.zenmo.email;

import com.github.aliandr13.zenmo.user.AppUser;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Renders {@link EmailType#TEST}.
 */
@Component
public class TestEmailRenderer implements EmailRenderer {

    private static final String TEXT = "This is a test email. Zenmo can send email.";

    @Override
    public EmailType type() {
        return EmailType.TEST;
    }

    @Override
    public EmailContent render(AppUser user, Map<String, String> params) {
        return new EmailContent("Zenmo test email", TEXT, "<p>" + TEXT + "</p>");
    }
}
