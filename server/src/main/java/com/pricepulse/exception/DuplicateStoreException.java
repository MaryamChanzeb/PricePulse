package com.pricepulse.exception;

import org.springframework.http.HttpStatus;

/** An admin tried to add a store whose domain is already in the list (FR-38). */
public class DuplicateStoreException extends ApiException {

    public DuplicateStoreException() {
        super("A store with this domain already exists");
    }

    @Override
    public HttpStatus getStatus() {
        return HttpStatus.CONFLICT;
    }
}
