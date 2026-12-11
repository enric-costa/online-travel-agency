package com.ota.domain;

import java.time.Duration;

/**
 * What happened to one provider during a search: its status and how long it took.
 * It carries no exception or message; causes go to the log.
 */
public record ProviderOutcome(ProviderId provider, Status status, Duration elapsed) {

    public enum Status { SUCCESS, FAILED, TIMED_OUT }

    public ProviderOutcome {
        if (provider == null) {
            throw new IllegalArgumentException("provider must not be null");
        }
        if (status == null) {
            throw new IllegalArgumentException("status must not be null");
        }
        if (elapsed == null || elapsed.isNegative()) {
            throw new IllegalArgumentException("elapsed must not be null or negative but was " + elapsed);
        }
    }
}
