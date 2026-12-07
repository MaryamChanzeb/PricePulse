package com.pricepulse.exception;

import org.springframework.http.HttpStatus;

/** "Add by link": the server could not read a product and its price on the page the shopper pasted. */
public class UnreadablePageException extends ApiException {

    public UnreadablePageException() {
        super("No product price could be read from this link. Open the page with the Price Pulse extension instead.");
    }

    @Override
    public HttpStatus getStatus() {
        return HttpStatus.UNPROCESSABLE_ENTITY;
    }
}
