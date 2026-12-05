package com.pricepulse.service;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** E-mail is optional: off without MAIL_HOST, and a broken mail server never throws into the alert code. */
class EmailSenderTest {

    private final EmailMessage message = new EmailMessage("sara@mail.pk", "Price Pulse: alert\r\nBcc: x@evil.pk",
            "plain text", "<p>html</p>");

    @Test
    void withoutMailHostItIsOffAndSendsNothing() {
        EmailSender sender = new EmailSender("", 587, "", "", "", true);
        assertThat(sender.isEnabled()).isFalse();
        assertThat(sender.send(message)).isFalse();
    }

    @Test
    void withAMailServerTheMessageIsSentWithSubjectOnOneLine() throws Exception {
        JavaMailSender mail = mock(JavaMailSender.class);
        when(mail.createMimeMessage()).thenReturn(new MimeMessage(Session.getInstance(new Properties())));
        EmailSender sender = new EmailSender(mail, "alerts@pricepulse.pk");

        assertThat(sender.send(message)).isTrue();
        verify(mail).send(any(MimeMessage.class));
        assertThat(message.subject()).isEqualTo("Price Pulse: alert Bcc: x@evil.pk"); // no second header line
    }

    @Test
    void aFailingMailServerIsLoggedNotThrown() {
        JavaMailSender mail = mock(JavaMailSender.class);
        when(mail.createMimeMessage()).thenReturn(new MimeMessage(Session.getInstance(new Properties())));
        doThrow(new MailSendException("Connection refused")).when(mail).send(any(MimeMessage.class));

        assertThat(new EmailSender(mail, "alerts@pricepulse.pk").send(message)).isFalse();
    }
}
