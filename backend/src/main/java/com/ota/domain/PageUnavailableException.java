package com.ota.domain;

/** The result store failed while reading a page for a cursor. */
public class PageUnavailableException extends RuntimeException {

    public PageUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
