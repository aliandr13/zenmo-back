package com.github.aliandr13.zenmo.email;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Runs {@link EmailWorker} in the background while email is enabled.
 */
@Configuration
@EnableScheduling
@ConditionalOnBooleanProperty("zenmo.mail.enabled")
public class EmailSchedule {

    private final EmailWorker worker;

    /**
     * Constructor. Stops the startup when the SMTP server needs a login but no password is set.
     */
    public EmailSchedule(EmailWorker worker, @Value("${spring.mail.username:}") String username,
                         @Value("${spring.mail.password:}") String password) {
        if (!username.isBlank() && password.isBlank()) {
            throw new IllegalStateException(
                    "Email is enabled without an SMTP password: set ZENMO_MAIL_PASSWORD or ZENMO_MAIL_ENABLED=false");
        }
        this.worker = worker;
    }

    /**
     * Sends the due emails, then waits for the poll interval.
     */
    @Scheduled(fixedDelayString = "${zenmo.mail.poll-interval:10s}",
            initialDelayString = "${zenmo.mail.poll-interval:10s}")
    public void sendDueEmails() {
        worker.sendDueEmails();
    }
}
