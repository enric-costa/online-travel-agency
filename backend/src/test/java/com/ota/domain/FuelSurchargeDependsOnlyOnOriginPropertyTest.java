package com.ota.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class FuelSurchargeDependsOnlyOnOriginPropertyTest {

    private static final int CASES = 150;
    private static final List<String> AIRPORTS = List.of(
            "MAD", "BCN", "LHR", "CDG", "AMS", "FRA", "FCO", "LIS", "DUB", "ZRH", "VIE", "CPH", "XXA", "XXB");
    private static final List<String> COUNTRIES = List.of("ES", "GB", "FR", "NL", "DE", "IT", "PT");
    private static final List<String> CURRENCIES = List.of("EUR", "USD", "GBP");

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 3.7, 5.3</b>
     */
    @DisplayName("Feature: 017_dynamic_fuel_surcharge_blocklist, Property 2: The surcharge depends only on the origin")
    @ParameterizedTest(name = "Feature: 017_dynamic_fuel_surcharge_blocklist, Property 2: The surcharge depends "
            + "only on the origin [seed={0}]")
    @MethodSource("seeds")
    void surchargeDependsOnlyOnTheOrigin(long seed) {
        Random random = new Random(seed);
        // Some airports are deliberately left out of the directory, to cover unknown origins too.
        Map<String, String> directory = new HashMap<>();
        AIRPORTS.stream()
                .filter(code -> !code.startsWith("XX") || random.nextBoolean())
                .forEach(code -> directory.put(code, COUNTRIES.get(random.nextInt(COUNTRIES.size()))));
        Set<String> blocked = COUNTRIES.stream().filter(c -> random.nextBoolean()).collect(Collectors.toSet());
        BigDecimal amount = BigDecimal.valueOf(random.nextInt(100_000), 2);
        FuelSurchargePolicy policy = new FuelSurchargePolicy(
                code -> Optional.ofNullable(directory.get(code)), blocked::contains, amount);

        String origin = AIRPORTS.get(random.nextInt(AIRPORTS.size()));
        ProviderOffer first = offerFrom(random, origin);
        ProviderOffer second = offerFrom(random, origin);

        Money firstSurcharge = policy.surchargeFor(first);
        Money secondSurcharge = policy.surchargeFor(second);

        assertThat(secondSurcharge.amount())
                .as("surcharge of two offers from %s for seed %d", origin, seed)
                .isEqualTo(firstSurcharge.amount());
        assertThat(policy.surchargeFor(first)).as("same offer priced twice for seed %d", seed)
                .isEqualTo(firstSurcharge);
    }

    /** An offer whose first segment leaves from {@code origin}; everything else is independent. */
    private static ProviderOffer offerFrom(Random random, String origin) {
        int segmentCount = 1 + random.nextInt(3);
        List<FlightSegment> segments = new ArrayList<>();
        String from = origin;
        Instant time = Instant.parse("2026-01-01T06:00:00Z").plusSeconds(3600L * random.nextInt(48));
        for (int index = 0; index < segmentCount; index++) {
            String to = randomOtherAirport(random, from);
            String carrier = "" + (char) ('A' + random.nextInt(26)) + (char) ('A' + random.nextInt(26));
            Instant departure = time.plusSeconds(3600L * (1 + random.nextInt(5)));
            Instant arrival = departure.plusSeconds(3600L * (1 + random.nextInt(4)));
            segments.add(new FlightSegment(carrier, "Carrier " + carrier, carrier + (100 + random.nextInt(900)),
                    from, to, departure, arrival));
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
