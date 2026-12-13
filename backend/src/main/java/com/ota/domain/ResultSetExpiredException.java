package com.ota.domain;

/** The stored result set a cursor points to is absent, expired, deleted or not ready. */
public class ResultSetExpiredException extends RuntimeException {

    public ResultSetExpiredException(String message) {
        super(message);
    }
}
