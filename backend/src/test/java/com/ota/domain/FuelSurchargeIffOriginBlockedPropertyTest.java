package com.ota.domain;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import com.ota.infrastructure.provider.OfferGenerator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class FuelSurchargeIffOriginBlockedPropertyTest {

    private static final int CASES = 150;
    private static final int OFFERS_PER_CASE = 10;

    private static final List<String> AIRPORTS = List.of("LHR", "BCN", "MAD", "CDG", "AMS", "FRA", "JFK", "LIS",
            "ARN", "DUB", "FCO", "MUC");
    private static final List<String> COUNTRIES = List.of("GB", "ES", "FR", "NL", "DE", "US", "PT", "SE", "IE", "IT");

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 3.1, 3.2, 3.3, 3.4, 3.6, 3.7</b>
     */
    @DisplayName("Feature: 017_dynamic_fuel_surcharge_blocklist, Property 1: The surcharge is charged if and only "
            + "if the origin country is blocked")
    @ParameterizedTest(name = "Feature: 017_dynamic_fuel_surcharge_blocklist, Property 1: The surcharge is charged "
            + "if and only if the origin country is blocked [seed={0}]")
    @MethodSource("seeds")
    void surchargeIsChargedIffOriginCountryIsBlocked(long seed) {
        Random random = new Random(seed);
        Map<String, String> directory = directory(random);
        BigDecimal amount = BigDecimal.valueOf(random.nextInt(100_001), 2);
        List<ProviderOffer> offers = new OfferGenerator(seed).offers(ProviderId.ALPHA, OFFERS_PER_CASE,
                OFFERS_PER_CASE);

        offers.forEach(offer -> {
            String origin = offer.segments().getFirst().origin();
            Set<String> blocked = blocklist(random, directory, offer);
            FuelSurchargePolicy policy = new FuelSurchargePolicy(
                    code -> Optional.ofNullable(directory.get(code)), blocked::contains, amount);

            boolean originBlocked = directory.containsKey(origin) && blocked.contains(directory.get(origin));
            Money surcharge = policy.surchargeFor(offer);

            assertThat(surcharge.amount())
                    .as("seed %d, origin %s, blocked %s", seed, origin, blocked)
                    .isEqualByComparingTo(originBlocked ? amount : BigDecimal.ZERO);
            assertThat(surcharge.amount().scale()).isEqualTo(2);
            assertThat(surcharge.currency()).isEqualTo(offer.price().currency());
        });
    }

    /** Each airport gets a random country, or is left out of the directory. */
    private static Map<String, String> directory(Random random) {
        Map<String, String> directory = new HashMap<>();
        AIRPORTS.stream()
                .filter(airport -> random.nextInt(5) != 0)
                .forEach(airport -> directory.put(airport, COUNTRIES.get(random.nextInt(COUNTRIES.size()))));
        return directory;
    }

    /**
     * A random blocklist. In half of the cases it blocks the countries of every airport of the offer except the
     * origin's country, so connections and destinations are blocked while the origin is not.
     */
    private static Set<String> blocklist(Random random, Map<String, String> directory, ProviderOffer offer) {
        Set<String> blocked = new HashSet<>();
        if (random.nextBoolean()) {
            COUNTRIES.stream().filter(country -> random.nextInt(3) == 0).forEach(blocked::add);
            return blocked;
        }
        String originCountry = directory.get(offer.segments().getFirst().origin());
        offer.segments().forEach(segment -> {
            Optional.ofNullable(directory.get(segment.origin())).ifPresent(blocked::add);
            Optional.ofNullable(directory.get(segment.destination())).ifPresent(blocked::add);
        });
        blocked.remove(originCountry);
        return blocked;
    }
}
