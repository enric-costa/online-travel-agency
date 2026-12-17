package com.ota.infrastructure.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The cursor of a request is malformed, was modified, or belongs to another search or filter. Answered as 400. */
@ResponseStatus(HttpStatus.BAD_REQUEST)
class InvalidCursorException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** The message never holds the content of the cursor. */
    InvalidCursorException(String message) {
        super(message);
    }
}
