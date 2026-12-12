package com.ota.integration;

/**
 * How one mock provider process behaves. Only a failure percent of 0 or 100 and fixed latencies are
 * used, so the provider status each behaviour produces is certain and never left to chance.
 */
public enum MockBehaviour {

    /** Answers every search at once. */
    HEALTHY(0, 0, 0),
    /** Answers every search with an HTTP 500 at once. */
    FAILING(0, 0, 100),
    /** Answers every search after {@link #SLOW_LATENCY_MS}, longer than the scenario provider timeout. */
    SLOW(MockBehaviour.SLOW_LATENCY_MS, MockBehaviour.SLOW_LATENCY_MS, 0);

    /** Fixed latency of {@link #SLOW}, above the {@code PT1S} provider timeout used by the scenarios. */
    public static final int SLOW_LATENCY_MS = 3_000;

    private final int minLatencyMs;
    private final int maxLatencyMs;
    private final int failurePercent;

    MockBehaviour(int minLatencyMs, int maxLatencyMs, int failurePercent) {
        this.minLatencyMs = minLatencyMs;
        this.maxLatencyMs = maxLatencyMs;
        this.failurePercent = failurePercent;
    }

    int minLatencyMs() {
        return minLatencyMs;
    }

    int maxLatencyMs() {
        return maxLatencyMs;
    }

    int failurePercent() {
        return failurePercent;
    }
}
