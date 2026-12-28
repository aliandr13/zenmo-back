package com.github.aliandr13.zenmo.email;

import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailParseException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EmailSenderTest {

    private final MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));
    private final JavaMailSender mailSender = mock(JavaMailSender.class);

    @Test
    void sendsTextAndHtmlFromTheConfiguredSender() throws Exception {
        EmailContent content = new TestEmailRenderer().render(null, Map.of()).orElseThrow();

        sender("Zenmo <no-reply@example.com>").send("user@example.com", content);

        verify(mailSender).send(message);
        assertThat(message.getFrom()[0]).hasToString("Zenmo <no-reply@example.com>");
        assertThat(message.getRecipients(Message.RecipientType.TO)[0]).hasToString("user@example.com");
        assertThat(message.getSubject()).isEqualTo("Zenmo test email");
        message.saveChanges();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        message.writeTo(out);
        assertThat(out.toString(StandardCharsets.UTF_8)).contains("text/plain", "text/html",
                "<p>This is a test email. Zenmo can send email.</p>");
    }

    @Test
    void invalidSenderIsAMailException() {
        EmailSender sender = sender("not an address <");

        assertThatThrownBy(() -> sender.send("user@example.com", new EmailContent("s", "t", "h")))
                .isInstanceOf(MailParseException.class);
        verify(mailSender, never()).send(any(MimeMessage.class));
    }

    @Test
    void failureToCloseTheConnectionAfterSendingIsNotAnError() throws Exception {
        Transport transport = mock(Transport.class);
        doThrow(new MessagingException("no reply to QUIT")).when(transport).close();

        assertThatCode(() -> sendOver(transport)).doesNotThrowAnyException();

        verify(transport).sendMessage(any(), any());
    }

    @Test
    void rejectedEmailIsAnErrorEvenIfClosingFailsToo() throws Exception {
        Transport transport = mock(Transport.class);
        doThrow(new MessagingException("rejected")).when(transport).sendMessage(any(), any());
        assertThatThrownBy(() -> sendOver(transport)).isInstanceOf(MailSendException.class);

        doThrow(new MessagingException("no reply to QUIT")).when(transport).close();
        assertThatThrownBy(() -> sendOver(transport)).isInstanceOf(MailSendException.class);
    }

    @Test
    void failedConnectionIsAnError() {
        assertThatThrownBy(() -> sendOver(null)).isInstanceOf(MailSendException.class);
    }

    /** Sends with Spring's real mail sender; {@code null} = the connection fails. */
    private static void sendOver(Transport transport) {
        JavaMailSenderImpl realSender = new JavaMailSenderImpl() {
            @Override
            protected Transport connectTransport() throws MessagingException {
                if (transport == null) {
                    throw new MessagingException("connection refused");
                }
                return transport;
            }
        };
        new EmailSender(realSender, new EmailProperties(true, "no-reply@example.com", Duration.ofSeconds(10)))
                .send("user@example.com", new EmailContent("s", "t", "h"));
    }

    private EmailSender sender(String from) {
        when(mailSender.createMimeMessage()).thenReturn(message);
        return new EmailSender(mailSender, new EmailProperties(true, from, Duration.ofSeconds(10)));
    }
}
