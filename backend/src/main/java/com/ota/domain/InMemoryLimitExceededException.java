package com.ota.domain;

/** Thrown inside a Provider call when the in-memory miss path would hold more offers than the configured limit. */
public final class InMemoryLimitExceededException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public InMemoryLimitExceededException(long limit) {
        super("in-memory offer limit of " + limit + " exceeded");
    }
}
