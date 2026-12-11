package com.ota.spike;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.FakeFlightProvider;
import com.ota.domain.FlightProvider;
import com.ota.domain.FlightSearch;
import com.ota.domain.ProviderId;
import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Concurrency spike (spec 003, task 2.2, requirements 6.1 and 6.5).
 *
 * <p>Compares a {@code CompletableFuture} strategy on a bounded platform pool with a virtual-thread
 * strategy. Excluded from the default suite. Run on demand with {@code mvn test -Pspike} from
 * {@code backend}. Results are printed to the console and written to {@code target/spike-results.txt}.
 * They come from fake providers on one machine, so they show scheduling behaviour, not network performance.
 */
@Tag("spike")
class ConcurrencySpikeTest {

    private static final int POOL_SIZE = 32;
    private static final Duration DELAY = Duration.ofMillis(200);
    private static final FlightSearch SEARCH = new FlightSearch("BCN", "LHR", LocalDate.of(2030, 1, 15));
    private static final StringBuilder REPORT = new StringBuilder();

    private static List<Supplier<AggregationStrategy>> strategies() {
        return List.of(() -> new CompletableFutureStrategy(POOL_SIZE), VirtualThreadStrategy::new);
    }

    private static List<FlightProvider> delayedProviders() {
        return Arrays.stream(ProviderId.values())
                .<FlightProvider>map(id -> FakeFlightProvider.returningAfter(id, DELAY, List.of()))
                .toList();
    }

    @Test
    void workloadA_threeProvidersAt200ms_50repetitions() throws Exception {
        for (var factory : strategies()) {
            try (AggregationStrategy strategy = factory.get()) {
                var providers = delayedProviders();
                strategy.search(providers, SEARCH, Duration.ofSeconds(5)); // warm-up, not measured
                List<Long> millis = new ArrayList<>();
                for (int i = 0; i < 50; i++) {
                    long start = System.nanoTime();
                    int answered = strategy.search(providers, SEARCH, Duration.ofSeconds(5));
                    millis.add((System.nanoTime() - start) / 1_000_000);
                    assertThat(answered).isEqualTo(3);
                }
                var sorted = millis.stream().sorted().toList();
                long median = sorted.get(sorted.size() / 2);
                long p95 = sorted.get((int) Math.ceil(sorted.size() * 0.95) - 1);
                report("A", strategy, "median=" + median + " ms, p95=" + p95 + " ms");
            }
        }
    }

    @Test
    void workloadB_500concurrentSearches() throws Exception {
        int searches = 500;
        for (var factory : strategies()) {
            try (AggregationStrategy strategy = factory.get()) {
                var providers = delayedProviders();
                int baseline = platformThreads();
                var peak = new AtomicInteger(baseline);
                var sampling = new AtomicBoolean(true);
                Thread sampler = Thread.ofPlatform().daemon().start(() -> {
                    while (sampling.get()) {
                        peak.accumulateAndGet(platformThreads(), Math::max);
                        sleepQuietly(2);
                    }
                });
                int answered;
                long start = System.nanoTime();
                // Callers are virtual threads for both strategies so they do not distort the platform thread count.
                try (ExecutorService callers = Executors.newVirtualThreadPerTaskExecutor()) {
                    List<Future<Integer>> results = IntStream.range(0, searches)
                            .mapToObj(i -> callers.submit(
                                    () -> strategy.search(providers, SEARCH, Duration.ofSeconds(60))))
                            .toList();
                    int total = 0;
                    for (Future<Integer> result : results) {
                        total += result.get();
                    }
                    answered = total;
                }
                long totalMillis = (System.nanoTime() - start) / 1_000_000;
                sampling.set(false);
                sampler.join();
                report("B", strategy, "total=" + totalMillis + " ms, peak platform threads="
                        + peak.get() + " (baseline " + baseline + ", +" + (peak.get() - baseline)
                        + "), provider answers=" + answered + "/" + searches * 3);
                assertThat(answered).isEqualTo(searches * 3);
            }
        }
    }

    @Test
    void workloadC_oneProviderBlocksForever() throws Exception {
        Duration timeout = Duration.ofSeconds(1);
        for (var factory : strategies()) {
            try (AggregationStrategy strategy = factory.get()) {
                var providers = List.<FlightProvider>of(
                        FakeFlightProvider.returningAfter(ProviderId.ALPHA, DELAY, List.of()),
                        FakeFlightProvider.returningAfter(ProviderId.BETA, DELAY, List.of()),
                        FakeFlightProvider.blockingUntilInterrupted(ProviderId.GAMMA));
                long start = System.nanoTime();
                int answered = strategy.search(providers, SEARCH, timeout);
                long millis = (System.nanoTime() - start) / 1_000_000;
                Thread.sleep(300); // let an interrupted call unwind before measuring
                report("C", strategy, "time to return=" + millis + " ms, answered=" + answered
                        + ", calls still in flight=" + strategy.callsInFlight()
                        + ", busy pool threads=" + strategy.busyPoolThreads());
                assertThat(answered).isEqualTo(2);
            }
        }
    }

    private static int platformThreads() {
        return ManagementFactory.getThreadMXBean().getThreadCount();
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static synchronized void report(String workload, AggregationStrategy strategy, String result)
            throws java.io.IOException {
        String line = "SPIKE workload " + workload + " | " + strategy.name() + " | " + result;
        System.out.println(line);
        REPORT.append(line).append(System.lineSeparator());
        java.nio.file.Files.writeString(java.nio.file.Path.of("target", "spike-results.txt"), REPORT.toString());
    }
}
