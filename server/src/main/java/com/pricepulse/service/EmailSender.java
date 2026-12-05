package com.pricepulse.service;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.util.Properties;

/**
 * Sends e-mail through the SMTP server given in MAIL_HOST, MAIL_PORT, MAIL_USERNAME, MAIL_PASSWORD (environment
 * variables, never in the repository). Without MAIL_HOST it is switched off: nothing is sent, one line is logged,
 * and the server starts and works as before. A failed e-mail is logged and never breaks the alert itself.
 */
@Component
public class EmailSender {

    static final int TIMEOUT_MS = 10_000;
    private static final Logger log = LoggerFactory.getLogger(EmailSender.class);

    private final JavaMailSender mailSender; // null when e-mail is off
    private final String from;

    @Autowired
    public EmailSender(@Value("${pricepulse.mail.host:}") String host,
                       @Value("${pricepulse.mail.port:587}") int port,
                       @Value("${pricepulse.mail.username:}") String username,
                       @Value("${pricepulse.mail.password:}") String password,
                       @Value("${pricepulse.mail.from:}") String from,
                       @Value("${pricepulse.mail.starttls:true}") boolean startTls) {
        this(build(host, port, username, password, startTls), from.isBlank() ? username : from);
        if (mailSender == null) {
            log.info("E-mail alerts are off (MAIL_HOST is not set). Alerts still appear on the dashboard.");
        } else {
            log.info("E-mail alerts are on (SMTP server {}:{})", host, port);
        }
    }

    /** For tests: any JavaMailSender, or null for "off". */
    EmailSender(JavaMailSender mailSender, String from) {
        this.mailSender = mailSender;
        this.from = from;
    }

    private static JavaMailSender build(String host, int port, String username, String password, boolean startTls) {
        if (host == null || host.isBlank()) {
            return null;
        }
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(host.trim());
        sender.setPort(port);
        sender.setDefaultEncoding("UTF-8");
        Properties properties = sender.getJavaMailProperties();
        if (username != null && !username.isBlank()) {
            sender.setUsername(username.trim());
            sender.setPassword(password);
            properties.put("mail.smtp.auth", "true");
        }
        properties.put("mail.smtp.starttls.enable", String.valueOf(startTls));
        properties.put("mail.smtp.connectiontimeout", String.valueOf(TIMEOUT_MS));
        properties.put("mail.smtp.timeout", String.valueOf(TIMEOUT_MS));
        properties.put("mail.smtp.writetimeout", String.valueOf(TIMEOUT_MS));
        return sender;
    }

    public boolean isEnabled() {
        return mailSender != null;
    }

    /** Sends in the background, so a slow mail server never slows a shopper's request or the tracker. */
    @Async
    public void sendAsync(EmailMessage message) {
        send(message);
    }

    /** @return true when the SMTP server accepted the e-mail */
    public boolean send(EmailMessage message) {
        if (mailSender == null) {
            log.debug("E-mail off, not sent: {}", message.subject());
            return false;
        }
        try {
            MimeMessage mime = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(mime, true, "UTF-8");
            if (from != null && !from.isBlank()) {
                helper.setFrom(from);
            }
            helper.setTo(message.to());
            helper.setSubject(message.subject());
            helper.setText(message.text(), message.html());
            mailSender.send(mime);
            return true;
        } catch (MailException | MessagingException failed) {
            log.warn("E-mail \"{}\" was not sent: {}", message.subject(), failed.getMessage());
            return false;
        }
    }
}
