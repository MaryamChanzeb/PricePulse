package com.pricepulse.service;

/** One e-mail ready to send: recipient, subject (one line), plain-text body and the same body as HTML. */
public record EmailMessage(String to, String subject, String text, String html) {

    public EmailMessage {
        // a subject is one header line: shop titles must not be able to add headers
        subject = subject == null ? "" : subject.replaceAll("[\r\n]+", " ").trim();
    }
}
