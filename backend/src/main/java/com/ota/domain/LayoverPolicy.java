package com.ota.domain;

import java.time.Duration;

/**
 * Minimum and maximum time allowed between two consecutive segments of an itinerary.
 * A layover equal to either bound is valid.
 */
public record LayoverPolicy(Duration min, Duration max) {

    private static final Duration DEFAULT_MIN = Duration.ofMinutes(30);
    private static final Duration DEFAULT_MAX = Duration.ofHours(12);

    public LayoverPolicy {
        if (min == null) {
            throw new IllegalArgumentException("Minimum layover must not be null");
        }
        if (max == null) {
            throw new IllegalArgumentException("Maximum layover must not be null");
        }
        if (min.isNegative()) {
            throw new IllegalArgumentException("Minimum layover must not be negative but was " + min);
        }
        if (max.isNegative() || max.isZero()) {
            throw new IllegalArgumentException("Maximum layover must be greater than zero but was " + max);
        }
        if (max.compareTo(min) < 0) {
            throw new IllegalArgumentException(
                    "Maximum layover " + max + " must not be shorter than minimum layover " + min);
        }
    }

    /** 30 minutes minimum and 12 hours maximum. */
    public static LayoverPolicy defaults() {
        return new LayoverPolicy(DEFAULT_MIN, DEFAULT_MAX);
    }
}
