package com.pricepulse.tracker;

import java.net.URI;

/**
 * A page the server read. uri is the address the content belongs to: after redirects, or for an archived copy
 * the ORIGINAL shop address (so the readers see the same address the extension would).
 */
public record FetchedPage(URI uri, String contentType, String body) {

    /** The same content, presented as the page at another address. */
    public FetchedPage at(URI otherUri) {
        return new FetchedPage(otherUri, contentType, body);
    }
}
