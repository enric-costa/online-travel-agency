package com.ota.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class SearchRepeatedDeterminismPropertyTest {

    private static final int CASES = 150;
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final FlightSearch SEARCH = new FlightSearch("MAD", "LHR", LocalDate.of(2030, 1, 15));

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * **Validates: Requirements 5.7**
     */
    @DisplayName("Feature: 008_itinerary_validation, Property 6: Repeated search is deterministic")
    @ParameterizedTest(name = "Feature: 008_itinerary_validation, Property 6: Repeated search is deterministic "
            + "[seed={0}]")
    @MethodSource("seeds")
    void repeatedSearchGivesEqualItinerariesInTheSameOrder(long seed) {
        Random random = new Random(seed);
        ValidationOfferGenerator generator = new ValidationOfferGenerator(seed);
        LayoverPolicy policy = generator.policy();
        ItineraryValidator validator = ItineraryValidator.standard(policy);

        // Per provider: valid and invalid offers, with the same itinerary offered at different prices.
        List<List<ProviderOffer>> offersPerProvider = new ArrayList<>();
        for (ProviderId id : ProviderId.values()) {
            offersPerProvider.add(IntStream.range(0, random.nextInt(5))
                    .boxed()
                    .flatMap(i -> variants(generator, policy, random, id, i).stream())
                    .toList());
        }

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            AggregatedResult first = searchOnce(offersPerProvider, executor, validator, random);
            AggregatedResult second = searchOnce(offersPerProvider, executor, validator, random);

            assertThat(second.itineraries()).as("itineraries for seed %d", seed)
                    .containsExactlyElementsOf(first.itineraries());
        }
    }

    private static AggregatedResult searchOnce(List<List<ProviderOffer>> offersPerProvider, ExecutorService executor,
                                               ItineraryValidator validator, Random random) {
        ProviderId[] ids = ProviderId.values();
        // Delays differ between runs, so the completion order differs while the data stays the same.
        List<FlightProvider> providers = IntStream.range(0, ids.length)
                .<FlightProvider>mapToObj(i -> FakeFlightProvider.returningAfter(
                        ids[i], Duration.ofMillis(random.nextInt(30)), offersPerProvider.get(i)))
                .toList();
        return new SearchFlights(providers, executor, TIMEOUT, TestPolicies.markup(new Markup(BigDecimal.TEN)), validator, TestPolicies.noSurcharge()).search(SEARCH);
    }

    /** One generated offer (valid or broken) plus clones with the same segments at other prices and offer ids. */
    private static List<ProviderOffer> variants(ValidationOfferGenerator generator, LayoverPolicy policy,
                                                Random random, ProviderId id, int index) {
        ProviderOffer valid = generator.validOffer(policy);
        ProviderOffer base = random.nextBoolean() ? valid : generator.breakOneCondition(valid, policy).offer();
        return IntStream.range(0, 1 + random.nextInt(3))
                .mapToObj(v -> new ProviderOffer(id, "%s-%d-%d".formatted(id, index, v), base.segments(),
                        new Money(BigDecimal.valueOf(5000 + random.nextInt(5) * 1000L, 2), "EUR")))
                .toList();
    }
}
