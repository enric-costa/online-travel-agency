package com.ota.domain;

/**
 * The calling thread was interrupted while waiting for providers. In-flight calls have been
 * cancelled and the thread's interrupt flag is set again.
 */
public final class SearchInterruptedException extends RuntimeException {

    public SearchInterruptedException(String message, Throwable cause) {
        super(message, cause);
    }
}
