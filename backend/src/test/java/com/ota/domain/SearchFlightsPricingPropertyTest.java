package com.ota.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class SearchFlightsPricingPropertyTest {

    private static final int CASES = 150;
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final FlightSearch SEARCH = new FlightSearch("MAD", "LHR", LocalDate.of(2030, 1, 15));

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 4.3, 5.1, 5.3, 5.5</b>
     */
    @DisplayName("Feature: 007_cheapest_itinerary_with_markup, Property 8: The use case prices the cheapest offers "
            + "of the healthy providers")
    @ParameterizedTest(name = "Feature: 007_cheapest_itinerary_with_markup, Property 8: The use case prices the "
            + "cheapest offers of the healthy providers [seed={0}]")
    @MethodSource("seeds")
    void useCasePricesTheCheapestOffersOfTheHealthyProviders(long seed) {
        Random random = new Random(seed);
        Markup markup = new Markup(BigDecimal.valueOf(random.nextInt(10_001), 2));
        CollidingOfferGenerator generator = new CollidingOfferGenerator(seed);
        List<FlightProvider> providers = new ArrayList<>();
        List<ProviderOffer> answered = new ArrayList<>();

        for (ProviderId id : ProviderId.values()) {
            // Offers of different providers overlap on itineraries and often tie on price.
            List<ProviderOffer> offers = generator.collidingOffers(0, 6).stream()
                    .map(offer -> new ProviderOffer(id, offer.offerId() + "-" + id, offer.segments(), offer.price()))
                    .toList();
            if (random.nextInt(4) == 0) {
                providers.add(FakeFlightProvider.throwing(id, new IllegalStateException("down " + id)));
            } else {
                providers.add(FakeFlightProvider.returningAfter(id, Duration.ofMillis(random.nextInt(40)), offers));
                answered.addAll(offers);
            }
        }

        List<PricedItinerary> expected = CheapestOffers.select(answered).stream()
                .map(offer -> PricedItinerary.of(offer, markup, new Money(BigDecimal.ZERO, "EUR")))
                .toList();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            SearchFlights searchFlights = new SearchFlights(providers, executor, TIMEOUT, TestPolicies.markup(markup),
                    TestValidators.acceptAll(), TestPolicies.noSurcharge());
            List<PricedItinerary> first = searchFlights.search(SEARCH).itineraries();
            List<PricedItinerary> second = searchFlights.search(SEARCH).itineraries();

            assertThat(first).as("itineraries for seed %d", seed).containsExactlyElementsOf(expected);
            assertThat(first).as("every basePrice equals its offer price for seed %d", seed)
                    .allSatisfy(itinerary -> assertThat(itinerary.basePrice()).isEqualTo(itinerary.offer().price()));
            assertThat(second).as("repeat run for seed %d", seed).isEqualTo(first);
        }
    }
}
