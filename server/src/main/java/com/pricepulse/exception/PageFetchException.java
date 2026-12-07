package com.pricepulse.exception;

/**
 * The server could not read a shop page or an archived copy: the shop blocks automated requests (robots.txt or an
 * HTTP error), the address is not allowed (private network), the page is too large, or the request timed out.
 *
 * It is NOT an ApiException: it never reaches a shopper ("Add by link" answers with UnreadablePageException). The tracker, the archive lookup and the store discovery
 * catch it, note the reason and carry on with the next page (graceful fallback).
 */
public class PageFetchException extends RuntimeException {

    /** The HTTP status the site answered with, or 0 when there was no answer. */
    private final int status;

    public PageFetchException(String message) {
        this(message, 0);
    }

    public PageFetchException(String message, int status) {
        super(message);
        this.status = status;
    }

    public int getStatus() {
        return status;
    }
}
