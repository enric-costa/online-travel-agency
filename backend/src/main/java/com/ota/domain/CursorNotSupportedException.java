package com.ota.domain;

/** A cursor was used while results are not stored, so there is nothing to page through. */
public class CursorNotSupportedException extends RuntimeException {

    public CursorNotSupportedException(String message) {
        super(message);
    }
}
