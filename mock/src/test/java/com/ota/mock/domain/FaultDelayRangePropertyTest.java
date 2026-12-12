package com.ota.mock.domain;

import java.math.BigDecimal;
import java.util.SplittableRandom;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Property 3: the decided delay lies inside the latency range. */
class FaultDelayRangePropertyTest {

    private static final int CASES = 300;

    /** A well-formed policy and a request number; the string form is used in test names and messages. */
    record Case(FaultPolicy policy, long requestNumber) {
        @Override
        public String toString() {
            return "min=" + policy.minLatencyMillis() + ", max=" + policy.maxLatencyMillis()
                    + ", percent=" + policy.failurePercent() + ", seed=" + policy.seed()
                    + ", request=" + requestNumber;
        }
    }

    /** Edge cases first, then a fixed pseudo-random sequence so runs are reproducible. */
    static Stream<Case> cases() {
        SplittableRandom random = new SplittableRandom(20260109L);
        Stream<Case> edges = Stream.of(
                new Case(policy(0, 0, 0, 0), 1),
                new Case(policy(0, FaultPolicy.MAX_LATENCY_MILLIS, 100, -1), Long.MAX_VALUE),
                new Case(policy(FaultPolicy.MAX_LATENCY_MILLIS, FaultPolicy.MAX_LATENCY_MILLIS, 50, Long.MIN_VALUE), 2),
                new Case(policy(0, 1, 10, 42), 3),
                new Case(policy(5, 5, 0, 42), 1));
        Stream<Case> randoms = Stream.generate(() -> randomCase(random)).limit(CASES);
        return Stream.concat(edges, randoms);
    }

    private static Case randomCase(SplittableRandom random) {
        long min = random.nextLong(FaultPolicy.MAX_LATENCY_MILLIS + 1);
        // Every fourth case has min == max, the rest a random range above the minimum.
        long max = random.nextInt(4) == 0 ? min : min + random.nextLong(FaultPolicy.MAX_LATENCY_MILLIS - min + 1);
        int percent = random.nextInt(101);
        long requestNumber = random.nextBoolean() ? 1 + random.nextLong(10_000) : 1 + random.nextLong(Long.MAX_VALUE);
        return new Case(policy(min, max, percent, random.nextLong()), requestNumber);
    }

    private static FaultPolicy policy(long min, long max, int percent, long seed) {
        return new FaultPolicy(min, max, BigDecimal.valueOf(percent), seed);
    }

    /**
     * Feature: 009_mock_latency_and_failures, Property 3: The delay lies inside the latency range
     * <p><b>Validates: Requirements 2.1, 2.2</b>
     */
    @ParameterizedTest(name = "Feature: 009_mock_latency_and_failures, Property 3: The delay lies inside the latency range [{0}]")
    @MethodSource("cases")
    void delayLiesInsideTheLatencyRange(Case c) {
        long delay = c.policy().decide(c.requestNumber()).delayMillis();
        long min = c.policy().minLatencyMillis();
        long max = c.policy().maxLatencyMillis();

        assertTrue(delay >= min && delay <= max, c + ": delay " + delay + " not in [" + min + ", " + max + "]");
        if (min == max) {
            assertEquals(min, delay, c + ": delay must be exactly the minimum when min == max");
        }
    }
}
