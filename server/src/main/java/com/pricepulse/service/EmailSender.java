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
 * Sends the e-mail copy of every alert. Defaults: Gmail SMTP (smtp.gmail.com:587) with the account and sender
 * pricepulse.pk@gmail.com; the password (a Gmail app password) is read only from MAIL_PASSWORD, never from the
 * repository. Two modes:
 * <ul>
 *   <li>SMTP: the server can log in, so every alert e-mail is really sent.</li>
 *   <li>LOG: no password (or MAIL_HOST set empty), so nothing leaves the server; each e-mail is written to the log as
 *       "[Email Alert -> user from sender] subject". The alert itself is still saved and shown in the Alerts feed.</li>
 * </ul>
 * A failed e-mail is logged and never breaks the alert itself.
 */
@Component
public class EmailSender {

    public static final String DEFAULT_FROM = "pricepulse.pk@gmail.com";
    static final int TIMEOUT_MS = 10_000;
    private static final Logger log = LoggerFactory.getLogger(EmailSender.class);

    /** How alert e-mails leave the server. */
    public enum Mode { SMTP, LOG }

    private final JavaMailSender mailSender; // null in LOG mode
    private final String from;

    @Autowired
    public EmailSender(@Value("${pricepulse.mail.host:smtp.gmail.com}") String host,
                       @Value("${pricepulse.mail.port:587}") int port,
                       @Value("${pricepulse.mail.username:" + DEFAULT_FROM + "}") String username,
                       @Value("${pricepulse.mail.password:}") String password,
                       @Value("${pricepulse.mail.from:" + DEFAULT_FROM + "}") String from,
                       @Value("${pricepulse.mail.starttls:true}") boolean startTls) {
        this(build(host, port, username, password, startTls), pickFrom(from, username));
        if (mailSender == null) {
            log.info("E-mail alerts: LOG mode (no MAIL_PASSWORD / MAIL_HOST). Each alert e-mail from {} is written "
                    + "to this log; alerts still appear on the dashboard.", this.from);
        } else {
            log.info("E-mail alerts: SMTP mode ({}:{}), sent from {}", host, port, this.from);
        }
    }

    /** For tests: any JavaMailSender, or null for LOG mode. */
    EmailSender(JavaMailSender mailSender, String from) {
        this.mailSender = mailSender;
        this.from = from == null || from.isBlank() ? DEFAULT_FROM : from.trim();
    }

    private static String pickFrom(String from, String username) {
        if (from != null && !from.isBlank()) {
            return from;
        }
        return username != null && username.contains("@") ? username : DEFAULT_FROM;
    }

    /** SMTP needs a host, and a password whenever a user name is given (Gmail always needs both). */
    private static JavaMailSender build(String host, int port, String username, String password, boolean startTls) {
        if (host == null || host.isBlank()) {
            return null;
        }
        boolean hasUser = username != null && !username.isBlank();
        if (hasUser && (password == null || password.isBlank())) {
            return null;
        }
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(host.trim());
        sender.setPort(port);
        sender.setDefaultEncoding("UTF-8");
        Properties properties = sender.getJavaMailProperties();
        if (hasUser) {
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

    /** true when e-mails really leave the server (SMTP mode). */
    public boolean isEnabled() {
        return mailSender != null;
    }

    public Mode mode() {
        return mailSender == null ? Mode.LOG : Mode.SMTP;
    }

    /** The sender address every alert e-mail uses. */
    public String from() {
        return from;
    }

    /** Sends in the background, so a slow mail server never slows a shopper's request or the tracker. */
    @Async
    public void sendAsync(EmailMessage message) {
        send(message);
    }

    /** @return true when the SMTP server accepted the e-mail (always false in LOG mode) */
    public boolean send(EmailMessage message) {
        if (mailSender == null) {
            log.info("[Email Alert -> {} from {}] {}", message.to(), from, message.subject());
            return false;
        }
        try {
            MimeMessage mime = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(mime, true, "UTF-8");
            helper.setFrom(from);
            helper.setTo(message.to());
            helper.setSubject(message.subject());
            helper.setText(message.text(), message.html());
            mailSender.send(mime);
            log.info("[Email Alert -> {} from {}] sent: {}", message.to(), from, message.subject());
            return true;
        } catch (MailException | MessagingException failed) {
            log.warn("E-mail \"{}\" was not sent: {}", message.subject(), failed.getMessage());
            return false;
        }
    }
}
