package com.ota.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class SearchFlightsOutcomesPropertyTest {

    private static final int CASES = 150;
    private static final Duration TIMEOUT = Duration.ofMillis(150);
    private static final Duration SLOW = TIMEOUT.multipliedBy(3);
    private static final FlightSearch SEARCH = new FlightSearch("BCN", "LHR", LocalDate.of(2030, 1, 15));

    private enum Kind { SUCCESS, FAILURE, SLOW }

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 1.4, 2.7, 3.2, 3.5, 3.8</b>
     */
    @DisplayName("Feature: 003_concurrent_aggregation, Property 3: One outcome per provider, matching what the provider did")
    @ParameterizedTest(name = "Feature: 003_concurrent_aggregation, Property 3: One outcome per provider, matching what the provider did [seed={0}]")
    @MethodSource("seeds")
    void outcomesMatchWhatEachProviderDid(long seed) throws Exception {
        Random random = new Random(seed);
        ProviderId[] ids = ProviderId.values();
        // Every fifth seed forces the all-fail case (failures and timeouts only).
        boolean allFail = seed % 5 == 0;
        List<Kind> kinds = IntStream.range(0, ids.length)
                .mapToObj(i -> allFail ? (random.nextBoolean() ? Kind.FAILURE : Kind.SLOW) : randomKind(random))
                .toList();

        List<FlightProvider> providers = new ArrayList<>();
        List<ProviderOffer> expectedOffers = new ArrayList<>();
        for (int i = 0; i < ids.length; i++) {
            ProviderId id = ids[i];
            switch (kinds.get(i)) {
                case SUCCESS -> {
                    List<ProviderOffer> offers = offers(id, random.nextInt(4));
                    expectedOffers.addAll(offers);
                    providers.add(FakeFlightProvider.returningAfter(
                            id, Duration.ofMillis(random.nextInt(30)), offers));
                }
                case FAILURE -> providers.add(FakeFlightProvider.throwing(id, failure(id, random.nextInt(5))));
                case SLOW -> providers.add(FakeFlightProvider.returningAfter(id, SLOW, offers(id, 2)));
            }
        }

        AggregatedResult result;
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            result = new SearchFlights(providers, executor, TIMEOUT, TestPolicies.markup(new Markup(BigDecimal.ZERO)),
                    TestValidators.acceptAll(), TestPolicies.noSurcharge()).search(SEARCH);
        }

        assertThat(result.outcomes()).as("one outcome per provider, seed %d", seed).hasSize(ids.length);
        assertThat(result.outcomes().stream().map(ProviderOutcome::provider).toList())
                .as("configured order, seed %d", seed).containsExactly(ids);
        assertThat(result.outcomes().stream().map(ProviderOutcome::status).toList())
                .as("statuses for %s, seed %d", kinds, seed)
                .containsExactlyElementsOf(kinds.stream().map(SearchFlightsOutcomesPropertyTest::expectedStatus).toList());
        assertThat(result.itineraries().stream().map(PricedItinerary::offer).toList())
                .as("offers, seed %d", seed).isEqualTo(CheapestOffers.select(expectedOffers));
        if (allFail) {
            assertThat(result.itineraries()).as("all-fail yields no offers, seed %d", seed).isEmpty();
            assertThat(result.outcomes()).as("no success, seed %d", seed)
                    .noneMatch(o -> o.status() == ProviderOutcome.Status.SUCCESS);
        }
    }

    private static Kind randomKind(Random random) {
        return Kind.values()[random.nextInt(Kind.values().length)];
    }

    private static ProviderOutcome.Status expectedStatus(Kind kind) {
        return switch (kind) {
            case SUCCESS -> ProviderOutcome.Status.SUCCESS;
            case FAILURE -> ProviderOutcome.Status.FAILED;
            case SLOW -> ProviderOutcome.Status.TIMED_OUT;
        };
    }

    private static RuntimeException failure(ProviderId id, int variant) {
        return switch (variant) {
            case 0 -> new ProviderCommunicationException(id, OptionalInt.of(503), "unavailable", null);
            case 1 -> new ProviderCommunicationException(id, OptionalInt.empty(), "connection refused",
                    new java.io.IOException("refused"));
            case 2 -> new ProviderParsingException(id, "line 3", "malformed payload", null);
            case 3 -> new IllegalStateException("unexpected state");
            default -> new NullPointerException("unexpected null");
        };
    }

    private static List<ProviderOffer> offers(ProviderId id, int count) {
        return IntStream.range(0, count)
                .mapToObj(n -> new ProviderOffer(id, id + "-" + n, List.of(new FlightSegment(
                        "IB", "Iberia", "IB" + (100 + n), "BCN", "LHR",
                        Instant.parse("2030-01-15T08:00:00Z"), Instant.parse("2030-01-15T10:00:00Z"))),
                        new Money(BigDecimal.valueOf(100 + n), "EUR")))
                .toList();
    }
}
