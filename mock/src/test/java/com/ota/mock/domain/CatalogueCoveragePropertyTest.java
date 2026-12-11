package com.ota.mock.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Feature: 001_mock_provider_service, Property 3: Catalogue coverage invariants.
 *
 * <p>For every seed, window and Catalogue Day the itineraries departing that day must contain
 * direct and connecting itineraries, itineraries offered by one, by several and by all providers,
 * at least one invalid itinerary per defect kind, and different prices across the providers of a
 * shared itinerary. The rules live in {@link CatalogueCoverageRules}.
 *
 * <p>Validates: Requirements 3.3, 3.4, 3.5, 3.6, 3.7, 3.8
 */
class CatalogueCoveragePropertyTest {

    private static final int CASES = 120;
    private static final long SEED_OF_SEEDS = 20260101L;

    /** A seed and a Catalogue Window of 1 to 3 days; the string form is used in test names and messages. */
    record Case(long seed, CatalogueWindow window) {
        @Override
        public String toString() {
            return "seed=" + seed + ", window=" + window.startDate() + "+" + window.days() + "d";
        }
    }

    /** Fixed seeds so a failure is reproducible: the documented default, small values, then spread values. */
    static Stream<Case> cases() {
        SplittableRandom random = new SplittableRandom(SEED_OF_SEEDS);
        LongStream seeds = LongStream.concat(
                LongStream.of(42L, 0L, -1L, Long.MAX_VALUE, Long.MIN_VALUE),
                LongStream.generate(random::nextLong).limit(CASES - 5L));
        return seeds.boxed().map(seed -> new Case(seed, window(random)));
    }

    private static CatalogueWindow window(SplittableRandom random) {
        LocalDate start = LocalDate.of(2026, 1, 1).plusDays(random.nextInt(730));
        return new CatalogueWindow(start, 1 + random.nextInt(3));
    }

    @ParameterizedTest(name = "Feature: 001_mock_provider_service, Property 3: Catalogue coverage invariants [{0}]")
    @MethodSource("cases")
    void catalogueCoversEveryRequiredKindOnEveryDay(Case c) {
        FlightCatalogue catalogue = CatalogueGenerator.generate(c.seed(), c.window());

        c.window().dates().forEach(day -> {
            List<CatalogueItinerary> itineraries = CatalogueCoverageRules.itinerariesOn(catalogue, day);
            CatalogueCoverageRules.assertKindsCovered(c + ", day=" + day, itineraries);
        });
    }

    @ParameterizedTest(name = "Feature: 001_mock_provider_service, Property 3: Catalogue coverage invariants (prices) [{0}]")
    @MethodSource("cases")
    void sharedItinerariesHaveDifferentPricesOnEveryDay(Case c) {
        FlightCatalogue catalogue = CatalogueGenerator.generate(c.seed(), c.window());

        c.window().dates().forEach(day -> {
            List<CatalogueItinerary> itineraries = CatalogueCoverageRules.itinerariesOn(catalogue, day);
            CatalogueCoverageRules.assertPricesCovered(c + ", day=" + day, itineraries);
        });
    }
}
