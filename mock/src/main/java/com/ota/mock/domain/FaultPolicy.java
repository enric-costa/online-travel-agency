package com.ota.mock.domain;

import java.math.BigDecimal;
import java.util.SplittableRandom;

/**
 * Validated fault settings of the mock. {@link #decide(long)} is a pure function of the seed and the request
 * number, so the same arguments always give the same decision.
 */
public record FaultPolicy(long minLatencyMillis, long maxLatencyMillis, BigDecimal failurePercent, long seed) {

    public static final long MAX_LATENCY_MILLIS = 60_000;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** No delay and no failures. */
    public static final FaultPolicy OFF = new FaultPolicy(0, 0, BigDecimal.ZERO, 42);

    public FaultPolicy {
        if (minLatencyMillis < 0) {
            throw new IllegalArgumentException("minLatencyMillis must be at least 0 but was " + minLatencyMillis);
        }
        if (maxLatencyMillis < minLatencyMillis) {
            throw new IllegalArgumentException("maxLatencyMillis must be greater than or equal to minLatencyMillis ("
                    + minLatencyMillis + ") but was " + maxLatencyMillis);
        }
        if (maxLatencyMillis > MAX_LATENCY_MILLIS) {
            throw new IllegalArgumentException(
                    "maxLatencyMillis must be at most " + MAX_LATENCY_MILLIS + " but was " + maxLatencyMillis);
        }
        if (failurePercent == null
                || failurePercent.signum() < 0
                || failurePercent.compareTo(HUNDRED) > 0) {
            throw new IllegalArgumentException("failurePercent must be between 0 and 100 but was " + failurePercent);
        }
    }

    /** The decision for the {@code requestNumber}-th search request (starting at 1). */
    public FaultDecision decide(long requestNumber) {
        SplittableRandom random = new SplittableRandom(mix(seed, requestNumber));
        long delay = minLatencyMillis + random.nextLong(maxLatencyMillis - minLatencyMillis + 1);
        boolean failure = random.nextDouble() * 100 < failurePercent.doubleValue();
        return new FaultDecision(delay, failure);
    }

    /** SplitMix64 finaliser over the seed and the request number, so neighbouring numbers give unrelated streams. */
    private static long mix(long seed, long requestNumber) {
        long z = seed + requestNumber * 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}
