package com.github.aliandr13.zenmo.email;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.nio.charset.StandardCharsets;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.mail.MailParseException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

/**
 * Sends one email over SMTP ({@code spring.mail.*}).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EmailSender {

    private final JavaMailSender mailSender;
    private final EmailProperties properties;

    /**
     * Sends the email and returns once the SMTP server has accepted it.
     *
     * @throws org.springframework.mail.MailException if it can't be built or sent
     */
    public void send(String to, EmailContent content) {
        MimeMessage message = mailSender.createMimeMessage();
        try {
            MimeMessageHelper helper = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
            helper.setFrom(properties.from());
            helper.setTo(to);
            helper.setSubject(content.subject());
            helper.setText(content.text(), content.html());
        } catch (MessagingException e) {
            throw new MailParseException(e);
        }
        try {
            mailSender.send(message);
        } catch (MailSendException e) {
            // Without failed messages the server has accepted the email and only closing the connection failed:
            // a retry would deliver it twice. Connection and send errors always list the message.
            if (!e.getFailedMessages().isEmpty()) {
                throw e;
            }
            log.warn("Email sent, but closing the SMTP connection failed: {}", e.toString());
        }
    }
}
