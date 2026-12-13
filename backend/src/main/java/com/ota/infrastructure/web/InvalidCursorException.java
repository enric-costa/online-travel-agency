package com.ota.infrastructure.web;

/**
 * A cursor that cannot be used: malformed, wrongly signed, of another version or search, or sent while
 * results are not stored. The message never holds cursor content.
 */
public class InvalidCursorException extends RuntimeException {

    public InvalidCursorException(String message) {
        super(message);
    }

    public InvalidCursorException(String message, Throwable cause) {
        super(message, cause);
    }
}
