package com.ota.mock.domain;

import java.math.BigDecimal;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class FaultFailureSharePropertyTest {

    private static final long MASTER_SEED = 20240909L;
    private static final int RANDOM_CASES = 120;
    private static final int REQUESTS = 10_000;
    private static final double TOLERANCE_POINTS = 3.0;

    /** A fault seed and a failure percent; the string form is used in test names and messages. */
    record Case(long seed, BigDecimal percent) {
        FaultPolicy policy() {
            return new FaultPolicy(0, 0, percent, seed);
        }

        @Override
        public String toString() {
            return "seed=" + seed + ", percent=" + percent.toPlainString();
        }
    }

    /** Edge percents (0, 100, near them) with edge seeds, plus reproducible pseudo-random seeds and percents. */
    static Stream<Case> cases() {
        SplittableRandom random = new SplittableRandom(MASTER_SEED);
        Stream<Long> edgeSeeds = Stream.of(0L, 1L, -1L, 42L, Long.MAX_VALUE, Long.MIN_VALUE);
        Stream<Case> edges = edgeSeeds.flatMap(seed -> Stream.of("0", "100", "0.01", "99.99", "50")
                .map(percent -> new Case(seed, new BigDecimal(percent))));
        Stream<Case> randoms = LongStream.generate(random::nextLong).limit(RANDOM_CASES)
                .mapToObj(seed -> new Case(seed, BigDecimal.valueOf(random.nextInt(10_001), 2)));
        return Stream.concat(edges, randoms);
    }

    private static long failures(FaultPolicy policy) {
        return LongStream.rangeClosed(1, REQUESTS).filter(n -> policy.decide(n).failure()).count();
    }

    // Feature: 009_mock_latency_and_failures, Property 5: The failure share approaches the failure percent
    // Validates: Requirements 3.3, 3.4, 3.5
    @ParameterizedTest(name = "Feature: 009_mock_latency_and_failures, Property 5: The failure share approaches the failure percent [{0}]")
    @MethodSource("cases")
    void failureShareIsWithinThreePointsOfThePercent(Case c) {
        long failures = failures(c.policy());
        double sharePercent = failures * 100.0 / REQUESTS;

        assertThat(sharePercent)
                .as("failure share over requests 1..%d for %s", REQUESTS, c)
                .isBetween(c.percent().doubleValue() - TOLERANCE_POINTS, c.percent().doubleValue() + TOLERANCE_POINTS);
        if (c.percent().signum() == 0) {
            assertThat(failures).as("no failures at 0 percent for %s", c).isZero();
        }
        if (c.percent().compareTo(BigDecimal.valueOf(100)) == 0) {
            assertThat(failures).as("all requests fail at 100 percent for %s", c).isEqualTo(REQUESTS);
        }
    }

    // Feature: 009_mock_latency_and_failures, Property 5: The failure share approaches the failure percent
    // Validates: Requirements 3.3, 3.4, 3.5
    @ParameterizedTest(name = "Feature: 009_mock_latency_and_failures, Property 5: The same sequence fails on the same request numbers [{0}]")
    @MethodSource("cases")
    void repeatingTheSequenceGivesTheSameFailingNumbers(Case c) {
        FaultPolicy policy = c.policy();
        FaultPolicy equalPolicy = c.policy();

        var first = LongStream.rangeClosed(1, REQUESTS).filter(n -> policy.decide(n).failure()).boxed().toList();
        var second = LongStream.rangeClosed(1, REQUESTS).filter(n -> equalPolicy.decide(n).failure()).boxed().toList();

        assertThat(second).as("failing request numbers repeated for %s", c).isEqualTo(first);
    }
}
