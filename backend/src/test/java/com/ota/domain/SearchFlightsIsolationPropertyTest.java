package com.ota.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class SearchFlightsIsolationPropertyTest {

    private static final int CASES = 150;
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /** What a search yields, ignoring elapsed times, which differ between runs. */
    private record Observed(List<PricedItinerary> itineraries, List<ProviderId> providers,
                            List<ProviderOutcome.Status> statuses) {
        static Observed of(AggregatedResult result) {
            return new Observed(
                    result.itineraries(),
                    result.outcomes().stream().map(ProviderOutcome::provider).toList(),
                    result.outcomes().stream().map(ProviderOutcome::status).toList());
        }
    }

    /**
     * <b>Validates: Requirements 7.3</b>
     */
    @DisplayName("Feature: 003_concurrent_aggregation, Property 4: Concurrent searches do not affect each other")
    @ParameterizedTest(name = "Feature: 003_concurrent_aggregation, Property 4: Concurrent searches do not affect"
            + " each other [seed={0}]")
    @MethodSource("seeds")
    void concurrentSearchesYieldWhatEachYieldsAlone(long seed) throws Exception {
        Random random = new Random(seed);
        List<FlightProvider> providers = providers(random);
        List<FlightSearch> searches = searches(random);

        try (ExecutorService providerExecutor = Executors.newVirtualThreadPerTaskExecutor();
                ExecutorService callers = Executors.newVirtualThreadPerTaskExecutor()) {
            SearchFlights useCase = new SearchFlights(providers, providerExecutor, TIMEOUT, TestPolicies.markup(new Markup(new BigDecimal("5"))),
                    TestValidators.acceptAll(), TestPolicies.noSurcharge());

            List<Observed> alone = searches.stream().map(s -> Observed.of(useCase.search(s))).toList();

            CountDownLatch go = new CountDownLatch(1);
            List<Future<Observed>> running = searches.stream()
                    .map(s -> callers.submit(() -> {
                        go.await();
                        return Observed.of(useCase.search(s));
                    }))
                    .toList();
            go.countDown();
            List<Observed> together = new ArrayList<>();
            for (Future<Observed> future : running) {
                together.add(future.get());
            }

            assertThat(together).as("concurrent results differ from solo results for seed %d", seed)
                    .isEqualTo(alone);
        }
    }

    /** Three providers whose offers and failures depend on the search and a per-seed salt. */
    private static List<FlightProvider> providers(Random random) {
        return List.of(ProviderId.ALPHA, ProviderId.BETA, ProviderId.GAMMA).stream()
                .<FlightProvider>map(id -> {
                    int salt = random.nextInt(1000);
                    Duration delay = Duration.ofMillis(random.nextInt(30));
                    return FakeFlightProvider.answering(id, delay, search -> answer(id, salt, search));
                })
                .toList();
    }

    private static List<ProviderOffer> answer(ProviderId id, int salt, FlightSearch search) {
        int key = Math.floorMod(search.hashCode() * 31 + id.hashCode() + salt, 7);
        if (key == 0) {
            throw new IllegalStateException("scripted failure for " + id + " " + search);
        }
        return IntStream.range(0, key - 1)
                .mapToObj(i -> offer(id, search, i))
                .toList();
    }

    private static ProviderOffer offer(ProviderId id, FlightSearch search, int index) {
        String tag = search.origin() + search.destination() + search.date() + "-" + id + "-" + index;
        Instant departure = search.date().atStartOfDay().toInstant(java.time.ZoneOffset.UTC).plusSeconds(3600L * (index + 1));
        FlightSegment segment = new FlightSegment("AA", "Air A", "AA" + (100 + index),
                search.origin(), search.destination(), departure, departure.plusSeconds(7200));
        return new ProviderOffer(id, tag, List.of(segment),
                new Money(BigDecimal.valueOf(100 + index + search.date().getDayOfMonth()), "EUR"));
    }

    private static List<FlightSearch> searches(Random random) {
        int count = 4 + random.nextInt(9);
        return IntStream.range(0, count)
                .mapToObj(i -> new FlightSearch(airport(random), airport(random),
                        LocalDate.of(2030, 1, 1).plusDays(random.nextInt(365))))
                .toList();
    }

    private static String airport(Random random) {
        return "" + (char) ('A' + random.nextInt(26)) + (char) ('A' + random.nextInt(26))
                + (char) ('A' + random.nextInt(26));
    }
}
