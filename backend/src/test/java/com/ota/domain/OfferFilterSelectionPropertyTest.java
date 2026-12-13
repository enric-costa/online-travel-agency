package com.ota.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class OfferFilterSelectionPropertyTest {

    private static final int CASES = 150;
    private static final List<String> CARRIERS = List.of("AA", "BA", "IB", "LH", "VY", "U2");
    private static final Instant DEPARTURE = Instant.parse("2030-01-15T08:00:00Z");

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 2.2, 2.4, 3.2, 4.4</b>
     */
    @DisplayName("Feature: 014_search_filters_and_ui, Property 1: The filter selects exactly the matching offers")
    @ParameterizedTest(name = "Feature: 014_search_filters_and_ui, Property 1: The filter selects exactly the matching offers [seed={0}]")
    @MethodSource("seeds")
    void filterSelectsExactlyTheMatchingOffers(long seed) {
        Random random = new Random(seed);
        List<PricedItinerary> offers = IntStream.range(0, random.nextInt(25))
                .mapToObj(i -> offer(random, i))
                .toList();
        OfferFilter filter = filter(random);

        List<PricedItinerary> selected = offers.stream().filter(filter::matches).toList();
        List<PricedItinerary> expected = offers.stream()
                .filter(o -> filter.maxPrice().map(max -> o.finalPrice().amount().compareTo(max) <= 0).orElse(true))
                .filter(o -> filter.carriers().isEmpty() || o.offer().segments().stream()
                        .anyMatch(s -> filter.carriers().contains(s.carrierCode())))
                .toList();

        assertThat(selected).as("selected offers for %s, seed %d", filter, seed).isEqualTo(expected);
        assertThat(offers.stream().filter(NONE_MATCHES::test).count())
                .as("empty filter selects every offer, seed %d", seed).isEqualTo(offers.size());
        assertThat(OfferFilter.NONE.isEmpty()).isTrue();
    }

    private static final java.util.function.Predicate<PricedItinerary> NONE_MATCHES = OfferFilter.NONE::matches;

    private static OfferFilter filter(Random random) {
        // Every fourth seed's draw is the empty filter, so the "selects everything" branch is exercised too.
        if (random.nextInt(4) == 0) {
            return OfferFilter.NONE;
        }
        Optional<BigDecimal> max = random.nextBoolean()
                ? Optional.of(price(random, 0, 500))
                : Optional.empty();
        Set<String> carriers = random.nextBoolean()
                ? CARRIERS.stream().filter(c -> random.nextInt(3) == 0).collect(Collectors.toSet())
                : Set.of();
        return new OfferFilter(max, carriers);
    }

    private static PricedItinerary offer(Random random, int index) {
        int segmentCount = 1 + random.nextInt(3);
        List<FlightSegment> segments = IntStream.range(0, segmentCount)
                .mapToObj(i -> segment(random, i))
                .toList();
        // Prices drawn from a small range so that offers sit exactly on the max price boundary.
        Money base = new Money(price(random, 0, 500), "EUR");
        ProviderOffer providerOffer = new ProviderOffer(ProviderId.values()[0], "O" + index, segments, base);
        Money finalPrice = new Money(price(random, 0, 500), "EUR");
        return new PricedItinerary("I" + index, providerOffer, base, BigDecimal.ZERO, finalPrice);
    }

    private static FlightSegment segment(Random random, int index) {
        String carrier = CARRIERS.get(random.nextInt(CARRIERS.size()));
        return new FlightSegment(carrier, carrier + " Airlines", carrier + (100 + index),
                "BCN", "LHR", DEPARTURE.plusSeconds(index * 7200L), DEPARTURE.plusSeconds(index * 7200L + 3600));
    }

    /** A price in whole tens of units with two decimals, so ties with the boundary are common. */
    private static BigDecimal price(Random random, int min, int max) {
        return BigDecimal.valueOf(min + random.nextInt((max - min) / 10 + 1) * 10L).setScale(2);
    }
}
