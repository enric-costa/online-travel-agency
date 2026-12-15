package com.ota.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class SearchFlightsOffersPropertyTest {

    private static final int CASES = 150;
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final FlightSearch SEARCH = new FlightSearch("MAD", "LHR", LocalDate.of(2030, 1, 15));

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 2.1, 2.2, 2.3, 2.4, 2.5, 3.1, 3.2, 3.3</b>
     */
    @DisplayName("Feature: 003_concurrent_aggregation, Property 2: Offers are the healthy providers' offers, "
            + "unchanged, in configured order")
    @ParameterizedTest(name = "Feature: 003_concurrent_aggregation, Property 2: Offers are the healthy providers' "
            + "offers, unchanged, in configured order [seed={0}]")
    @MethodSource("seeds")
    void offersAreTheHealthyProvidersOffersInConfiguredOrder(long seed) {
        Random random = new Random(seed);
        List<ProviderId> order = List.of(ProviderId.values());
        List<FlightProvider> providers = new ArrayList<>();
        List<ProviderOffer> expected = new ArrayList<>();

        for (ProviderId id : order) {
            List<ProviderOffer> offers = offers(random, id);
            // Delays of tens of ms, drawn independently, give a random completion order.
            Duration delay = Duration.ofMillis(random.nextInt(60));
            if (random.nextInt(4) == 0) {
                providers.add(FakeFlightProvider.throwing(id, failure(random, id)));
            } else {
                providers.add(FakeFlightProvider.returningAfter(id, delay, offers));
                expected.addAll(offers);
            }
        }

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            AggregatedResult result = new SearchFlights(providers, executor, TIMEOUT, TestPolicies.markup(new Markup(BigDecimal.ZERO)),
                    TestValidators.acceptAll(), TestPolicies.noSurcharge()).search(SEARCH);

            // One offer per itinerary: the cheapest of the healthy providers' offers, in first-seen order.
            assertThat(result.itineraries().stream().map(PricedItinerary::offer).toList())
                    .as("offers for seed %d", seed).containsExactlyElementsOf(CheapestOffers.select(expected));
        }
    }

    private static RuntimeException failure(Random random, ProviderId id) {
        return switch (random.nextInt(3)) {
            case 0 -> new ProviderCommunicationException(id, java.util.OptionalInt.empty(), "down " + id, null);
            case 1 -> new ProviderParsingException(id, "$", "bad payload " + id, null);
            default -> new IllegalStateException("unexpected " + id);
        };
    }

    private static List<ProviderOffer> offers(Random random, ProviderId id) {
        return IntStream.range(0, random.nextInt(5))
                .mapToObj(i -> offer(random, id, i))
                .toList();
    }

    private static ProviderOffer offer(Random random, ProviderId id, int index) {
        Instant departure = Instant.parse("2030-01-15T06:00:00Z").plusSeconds(random.nextInt(12 * 3600));
        FlightSegment segment = new FlightSegment("IB", "Iberia", "IB" + (100 + random.nextInt(900)),
                "MAD", "LHR", departure, departure.plusSeconds(7200 + random.nextInt(3600)));
        Money price = new Money(BigDecimal.valueOf(5000 + random.nextInt(50000), 2), "EUR");
        return new ProviderOffer(id, id + "-" + index + "-" + random.nextInt(100000), List.of(segment), price);
    }
}
