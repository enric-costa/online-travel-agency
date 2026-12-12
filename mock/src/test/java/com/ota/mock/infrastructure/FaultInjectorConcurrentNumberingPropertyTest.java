package com.ota.mock.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.ota.mock.domain.FaultDecision;
import com.ota.mock.domain.FaultPolicy;

class FaultInjectorConcurrentNumberingPropertyTest {

    private static final long MASTER_SEED = 20240610L;
    private static final int RANDOM_CASES = 120;
    private static final int MAX_REQUESTS = 200;
    private static final int MAX_THREADS = 16;

    /** Edge-case seeds plus a reproducible stream of pseudo-random seeds (at least 100 cases). */
    static Stream<Long> seeds() {
        Stream<Long> edges = Stream.of(0L, 1L, -1L, 42L, Long.MAX_VALUE, Long.MIN_VALUE);
        SplittableRandom random = new SplittableRandom(MASTER_SEED);
        Stream<Long> randoms = LongStream.generate(random::nextLong).limit(RANDOM_CASES).boxed();
        return Stream.concat(edges, randoms);
    }

    private static FaultPolicy policyFor(SplittableRandom random, long seed) {
        long min = random.nextLong(FaultPolicy.MAX_LATENCY_MILLIS + 1);
        long max = min + random.nextLong(FaultPolicy.MAX_LATENCY_MILLIS - min + 1);
        BigDecimal percent = BigDecimal.valueOf(random.nextInt(10_001), 2);
        return new FaultPolicy(min, max, percent, seed);
    }

    // Feature: 009_mock_latency_and_failures, Property 6: Concurrent requests receive exactly the decisions of numbers 1 to N
    // Validates: Requirements 4.2, 4.4
    @ParameterizedTest(name = "Feature: 009_mock_latency_and_failures, Property 6: "
            + "Concurrent requests receive exactly the decisions of numbers 1 to N [seed={0}]")
    @MethodSource("seeds")
    void concurrentCallsReceiveTheDecisionsOfNumbersOneToN(long seed) throws Exception {
        SplittableRandom random = new SplittableRandom(seed);
        FaultPolicy policy = policyFor(random, seed);
        int requests = 1 + random.nextInt(MAX_REQUESTS);
        int threads = 1 + random.nextInt(MAX_THREADS);

        AtomicLong recordedSleeps = new AtomicLong();
        FaultInjector injector = new FaultInjector(policy, millis -> recordedSleeps.incrementAndGet());

        List<FaultDecision> actual = runConcurrently(injector, requests, threads);

        List<FaultDecision> expected = LongStream.rangeClosed(1, requests).mapToObj(policy::decide).toList();
        assertThat(actual)
                .as("seed=%d policy=%s requests=%d threads=%d", seed, policy, requests, threads)
                .containsExactlyInAnyOrderElementsOf(expected);
        assertThat(recordedSleeps.get()).as("one sleep per call").isEqualTo(requests);
    }

    // Feature: 009_mock_latency_and_failures, Property 6: Concurrent requests receive exactly the decisions of numbers 1 to N (sequential equality)
    // Validates: Requirements 4.2, 4.4
    @ParameterizedTest(name = "Feature: 009_mock_latency_and_failures, Property 6: "
            + "Equal policies give equal sequential decision sequences [seed={0}]")
    @MethodSource("seeds")
    void equalPoliciesGiveEqualSequentialSequences(long seed) {
        SplittableRandom random = new SplittableRandom(seed);
        FaultPolicy policy = policyFor(random, seed);
        FaultPolicy equalPolicy = new FaultPolicy(policy.minLatencyMillis(), policy.maxLatencyMillis(),
                policy.failurePercent(), policy.seed());
        int requests = 1 + random.nextInt(MAX_REQUESTS);

        FaultInjector first = new FaultInjector(policy, millis -> { });
        FaultInjector second = new FaultInjector(equalPolicy, millis -> { });

        List<FaultDecision> firstSequence = Stream.generate(first::next).limit(requests).toList();
        List<FaultDecision> secondSequence = Stream.generate(second::next).limit(requests).toList();

        assertThat(secondSequence).as("seed=%d policy=%s requests=%d", seed, policy, requests)
                .isEqualTo(firstSequence);
    }

    private static List<FaultDecision> runConcurrently(FaultInjector injector, int requests, int threads)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<FaultDecision>> futures = new ArrayList<>();
            for (int i = 0; i < requests; i++) {
                Callable<FaultDecision> call = () -> {
                    start.await();
                    return injector.next();
                };
                futures.add(pool.submit(call));
            }
            start.countDown();
            List<FaultDecision> decisions = new ArrayList<>();
            for (Future<FaultDecision> future : futures) {
                decisions.add(future.get(30, TimeUnit.SECONDS));
            }
            return decisions;
        } finally {
            pool.shutdownNow();
        }
    }
}
