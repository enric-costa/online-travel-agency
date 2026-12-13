package com.ota.domain;

/**
 * A Follower waited the bound for a running flight and got no outcome. The flight keeps running
 * for its Leader.
 */
public final class FlightWaitTimeoutException extends RuntimeException {

    public FlightWaitTimeoutException(String message) {
        super(message);
    }
}
