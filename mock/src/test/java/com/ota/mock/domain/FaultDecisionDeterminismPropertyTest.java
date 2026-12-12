package com.ota.mock.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class FaultDecisionDeterminismPropertyTest {

    private static final long MASTER_SEED = 20240609L;
    private static final int RANDOM_CASES = 120;
    private static final int REQUESTS = 30;

    /** Edge-case seeds plus a reproducible stream of pseudo-random seeds (at least 100 cases). */
    static Stream<Long> seeds() {
        Stream<Long> edges = Stream.of(0L, 1L, -1L, 42L, Long.MAX_VALUE, Long.MIN_VALUE);
        SplittableRandom random = new SplittableRandom(MASTER_SEED);
        Stream<Long> randoms = LongStream.generate(random::nextLong).limit(RANDOM_CASES).boxed();
        return Stream.concat(edges, randoms);
    }

    // Feature: 009_mock_latency_and_failures, Property 4: The decision depends only on the seed and the request number
    // Validates: Requirements 4.1, 4.3
    @ParameterizedTest(name = "Feature: 009_mock_latency_and_failures, Property 4: "
            + "The decision depends only on the seed and the request number [seed={0}]")
    @MethodSource("seeds")
    void decisionDependsOnlyOnSeedAndRequestNumber(long seed) {
        SplittableRandom random = new SplittableRandom(seed);
        long min = random.nextLong(FaultPolicy.MAX_LATENCY_MILLIS + 1);
        long max = min + random.nextLong(FaultPolicy.MAX_LATENCY_MILLIS - min + 1);
        BigDecimal percent = BigDecimal.valueOf(random.nextInt(10_001), 2);
        FaultPolicy policy = new FaultPolicy(min, max, percent, seed);
        FaultPolicy equalPolicy = new FaultPolicy(min, max, percent, seed);

        List<Long> numbers = new ArrayList<>(LongStream.rangeClosed(1, REQUESTS).boxed().toList());
        numbers.add(1 + random.nextLong(Long.MAX_VALUE / 2));
        List<FaultDecision> expected = numbers.stream().map(policy::decide).toList();

        // Repeated calls give the same decision.
        assertThat(numbers.stream().map(policy::decide).toList())
                .as("seed=%d policy=%s: repeated calls", seed, policy)
                .isEqualTo(expected);

        // Any order of calls, interleaved with calls for other numbers, gives the same decision per number.
        List<Long> shuffled = new ArrayList<>(numbers);
        Collections.shuffle(shuffled, new java.util.Random(seed));
        for (long number : shuffled) {
            policy.decide(number + 1);
            assertThat(policy.decide(number))
                    .as("seed=%d policy=%s number=%d: after other calls", seed, policy, number)
                    .isEqualTo(expected.get(numbers.indexOf(number)));
        }

        // A separate, equal policy gives the same decisions.
        assertThat(numbers.stream().map(equalPolicy::decide).toList())
                .as("seed=%d policy=%s: separate equal policy", seed, policy)
                .isEqualTo(expected);
    }
}
