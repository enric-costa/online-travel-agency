package com.ota.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class SearchFlightsBudgetMarkupPropertyTest {

    private static final int CASES = 150;
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final FlightSearch SEARCH = new FlightSearch("MAD", "LHR", LocalDate.of(2030, 1, 15));

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 5.1, 5.2, 5.3, 5.4</b>
     */
    @DisplayName("Feature: 018_budget_carrier_markup, Property 4: The use case prices every kept itinerary "
            + "with the markup of its carriers")
    @ParameterizedTest(name = "Feature: 018_budget_carrier_markup, Property 4: The use case prices every kept "
            + "itinerary with the markup of its carriers [seed={0}]")
    @MethodSource("seeds")
    void useCasePricesEveryKeptItineraryWithTheMarkupOfItsCarriers(long seed) {
        Random random = new Random(seed);
        Markup standard = new Markup(BigDecimal.valueOf(random.nextInt(5_001), 2));
        Markup budget = new Markup(BigDecimal.valueOf(5_001 + random.nextInt(5_000), 2));
        CollidingOfferGenerator generator = new CollidingOfferGenerator(seed);
        List<FlightProvider> providers = new ArrayList<>();
        List<ProviderOffer> all = new ArrayList<>();
        Set<String> rejectedOfferIds = new HashSet<>();

        for (ProviderId id : ProviderId.values()) {
            // Offers of different providers overlap on itineraries and often tie on price.
            List<ProviderOffer> offers = generator.collidingOffers(0, 6).stream()
                    .map(offer -> new ProviderOffer(id, offer.offerId() + "-" + id, offer.segments(), offer.price()))
                    .toList();
            offers.stream().filter(offer -> random.nextInt(4) == 0)
                    .forEach(offer -> rejectedOfferIds.add(offer.offerId()));
            providers.add(FakeFlightProvider.returningAfter(id, Duration.ofMillis(random.nextInt(40)), offers));
            all.addAll(offers);
        }
        List<ProviderOffer> valid = all.stream().filter(offer -> !rejectedOfferIds.contains(offer.offerId())).toList();

        // Fake directory: each carrier is budget, full service or unknown, at random.
        Map<String, CarrierType> known = new HashMap<>();
        all.stream().flatMap(offer -> offer.segments().stream())
                .map(FlightSegment::carrierCode)
                .distinct()
                .forEach(code -> {
                    int roll = random.nextInt(5);
                    if (roll > 0) {
                        known.put(code, roll <= 2 ? CarrierType.BUDGET : CarrierType.FULL_SERVICE);
                    }
                });
        MarkupPolicy markupPolicy = new MarkupPolicy(standard, budget, code -> Optional.ofNullable(known.get(code)));
        FuelSurchargePolicy surchargePolicy = TestPolicies.noSurcharge();

        List<PricedItinerary> expected = CheapestOffers.select(valid).stream()
                .map(offer -> PricedItinerary.of(
                        offer, markupPolicy.markupFor(offer), surchargePolicy.surchargeFor(offer)))
                .toList();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            SearchFlights searchFlights = new SearchFlights(providers, executor, TIMEOUT, markupPolicy,
                    rejecting(rejectedOfferIds), surchargePolicy);
            List<PricedItinerary> first = searchFlights.search(SEARCH).itineraries();
            List<PricedItinerary> second = searchFlights.search(SEARCH).itineraries();

            assertThat(first).as("itineraries for seed %d", seed).containsExactlyElementsOf(expected);
            assertThat(second).as("repeat run for seed %d", seed).isEqualTo(first);
        }
    }

    /** A validator that rejects exactly the offers with the given ids. */
    private static ItineraryValidator rejecting(Set<String> offerIds) {
        return new ItineraryValidator(List.of(new ValidationRule() {
            @Override
            public RuleName name() {
                return RuleName.ARRIVAL_NOT_AFTER_DEPARTURE;
            }

            @Override
            public boolean isViolatedBy(ProviderOffer offer) {
                return offerIds.contains(offer.offerId());
            }
        }));
    }
}
