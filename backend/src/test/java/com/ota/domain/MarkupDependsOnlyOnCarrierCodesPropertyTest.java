package com.ota.domain;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
class MarkupDependsOnlyOnCarrierCodesPropertyTest {
    private static final int CASES = 150;
    private static final List<String> CARRIERS = List.of("FR", "U2", "VY", "IB", "BA", "LH", "AF", "KL", "ZZ", "Q9");
    private static final List<String> AIRPORTS = List.of(
            "MAD", "BCN", "LHR", "CDG", "AMS", "FRA", "FCO", "LIS", "DUB", "ZRH", "VIE", "CPH");
    private static final List<String> CURRENCIES = List.of("EUR", "USD", "GBP");
    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }
    /**
     * <b>Validates: Requirements 3.6, 5.3</b>
     */
    @DisplayName("Feature: 018_budget_carrier_markup, Property 2: The markup depends only on the carrier codes")
    @ParameterizedTest(name = "Feature: 018_budget_carrier_markup, Property 2: The markup depends only on the "
            + "carrier codes [seed={0}]")
    @MethodSource("seeds")
    void markupDependsOnlyOnTheCarrierCodes(long seed) {
        Random random = new Random(seed);
        // Some carriers are left out of the directory, to cover unknown carriers too.
        Map<String, CarrierType> directory = new HashMap<>();
        CARRIERS.forEach(code -> {
            if (random.nextInt(5) != 0) {
                directory.put(code, random.nextBoolean() ? CarrierType.BUDGET : CarrierType.FULL_SERVICE);
            }
        });
        Markup standard = new Markup(BigDecimal.valueOf(random.nextInt(5_000), 2));
        Markup budget = new Markup(BigDecimal.valueOf(5_000 + random.nextInt(5_001), 2));
        MarkupPolicy policy = new MarkupPolicy(standard, budget, code -> Optional.ofNullable(directory.get(code)));
        List<String> carrierCodes = IntStream.range(0, 1 + random.nextInt(4))
                .mapToObj(index -> CARRIERS.get(random.nextInt(CARRIERS.size())))
                .toList();
        ProviderOffer first = offerWithCarriers(random, carrierCodes);
        ProviderOffer second = offerWithCarriers(random, carrierCodes);
        Markup firstMarkup = policy.markupFor(first);
        Markup secondMarkup = policy.markupFor(second);
        assertThat(secondMarkup).as("markup of two offers flown by %s for seed %d", carrierCodes, seed)
                .isEqualTo(firstMarkup);
        assertThat(policy.markupFor(first)).as("same offer twice for seed %d", seed).isEqualTo(firstMarkup);
    }
    /** An offer flown by the given carriers in order; airports, numbers, times, price and provider are independent. */
    private static ProviderOffer offerWithCarriers(Random random, List<String> carrierCodes) {
        List<FlightSegment> segments = new ArrayList<>();
        String from = AIRPORTS.get(random.nextInt(AIRPORTS.size()));
        Instant time = Instant.parse("2026-01-01T06:00:00Z").plusSeconds(3600L * random.nextInt(48));
        for (String carrier : carrierCodes) {
            String to = randomOtherAirport(random, from);
            Instant departure = time.plusSeconds(3600L * (1 + random.nextInt(5)));
            Instant arrival = departure.plusSeconds(3600L * (1 + random.nextInt(4)));
            segments.add(new FlightSegment(carrier, "Carrier " + random.nextInt(1_000),
                    carrier + (100 + random.nextInt(900)), from, to, departure, arrival));
            from = to;
            time = arrival;
        }
        ProviderId provider = ProviderId.values()[random.nextInt(ProviderId.values().length)];
        Money price = new Money(BigDecimal.valueOf(random.nextInt(2_000_000), 2),
                CURRENCIES.get(random.nextInt(CURRENCIES.size())));
        return new ProviderOffer(provider, "offer-" + random.nextInt(1_000_000), segments, price);
    }
    private static String randomOtherAirport(Random random, String not) {
        List<String> candidates = AIRPORTS.stream().filter(code -> !code.equals(not)).toList();
        return candidates.get(random.nextInt(candidates.size()));
    }
}
