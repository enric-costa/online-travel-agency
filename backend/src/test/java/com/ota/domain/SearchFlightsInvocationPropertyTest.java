package com.ota.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class SearchFlightsInvocationPropertyTest {

    private static final int CASES = 150;
    /** Longer than any generated delay, short enough for blocked providers to keep the suite fast. */
    private static final Duration TIMEOUT = Duration.ofMillis(150);

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 1.1, 1.5</b>
     */
    @DisplayName("Feature: 003_concurrent_aggregation, Property 1: Each provider is invoked exactly once with the same search")
    @ParameterizedTest(name = "Feature: 003_concurrent_aggregation, Property 1: Each provider is invoked exactly once with the same search [seed={0}]")
    @MethodSource("seeds")
    void everyProviderIsInvokedExactlyOnceWithTheSameSearch(long seed) throws InterruptedException {
        Random random = new Random(seed);
        List<FakeFlightProvider> providers = Arrays.stream(ProviderId.values())
                .map(id -> randomProvider(random, id))
                .toList();
        FlightSearch search = randomSearch(random);

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            new SearchFlights(List.copyOf(providers), executor, TIMEOUT, TestPolicies.markup(new Markup(new BigDecimal("5"))),
                    TestValidators.acceptAll(), TestPolicies.noSurcharge()).search(search);
        }

        for (FakeFlightProvider provider : providers) {
            assertThat(provider.invocationCount())
                    .as("invocations of %s, seed %d", provider.id(), seed).isEqualTo(1);
            assertThat(provider.receivedSearches())
                    .as("search received by %s, seed %d", provider.id(), seed).containsExactly(search);
        }
    }

    private static FakeFlightProvider randomProvider(Random random, ProviderId id) {
        Duration delay = Duration.ofMillis(random.nextInt(40));
        return switch (random.nextInt(10)) {
            case 0, 1 -> FakeFlightProvider.throwing(id, new ProviderCommunicationException(
                    id, java.util.OptionalInt.empty(), "failure of " + id, null));
            case 2 -> FakeFlightProvider.throwing(id, new IllegalStateException("unexpected from " + id));
            case 3 -> FakeFlightProvider.blockingUntilInterrupted(id);
            case 4 -> FakeFlightProvider.returningAfter(id, delay, List.of());
            default -> FakeFlightProvider.returningAfter(id, delay, List.of(offer(id, random)));
        };
    }

    private static ProviderOffer offer(ProviderId id, Random random) {
        Instant departure = Instant.parse("2030-01-01T08:00:00Z").plusSeconds(random.nextInt(86_400));
        FlightSegment segment = new FlightSegment(
                "IB", "Iberia", "IB" + (100 + random.nextInt(900)), "MAD", "LHR",
                departure, departure.plusSeconds(3 * 3600));
        return new ProviderOffer(id, id + "-" + random.nextInt(10_000), List.of(segment),
                new Money(BigDecimal.valueOf(50 + random.nextInt(500)), "EUR"));
    }

    private static FlightSearch randomSearch(Random random) {
        String[] airports = {"MAD", "BCN", "LHR", "CDG", "JFK", "AMS"};
        return new FlightSearch(airports[random.nextInt(airports.length)], airports[random.nextInt(airports.length)],
                LocalDate.of(2030, 1, 1).plusDays(random.nextInt(365)));
    }
}
