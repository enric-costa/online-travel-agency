package com.ota.mock.domain;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.SplittableRandom;
import java.util.function.Predicate;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Feature: 001_mock_provider_service, Property 3: Catalogue coverage invariants.
 *
 * <p>For every seed, window and Catalogue Day the itineraries departing that day must contain
 * direct and connecting itineraries, itineraries offered by one, by several and by all providers,
 * at least one invalid itinerary per defect kind, and different prices across the providers of a
 * shared itinerary.
 *
 * <p>Validates: Requirements 3.3, 3.4, 3.5, 3.6, 3.7, 3.8
 */
class CatalogueCoveragePropertyTest {

    private static final int CASES = 120;
    private static final long SEED_OF_SEEDS = 20260101L;
    private static final int PROVIDER_COUNT = ProviderId.values().length;
    private static final Duration SHORT_LAYOVER_LIMIT = Duration.ofMinutes(30);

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
            List<CatalogueItinerary> itineraries = itinerariesOn(catalogue, day);
            String where = c + ", day=" + day;

            // Requirement 3.3
            assertExists(where, itineraries, "a direct itinerary", it -> it.segments().size() == 1);
            assertExists(where, itineraries, "a connecting itinerary", it -> it.segments().size() >= 2);

            // Requirements 3.4, 3.6, 3.8
            assertExists(where, itineraries, "an itinerary offered by exactly one provider", it -> offers(it) == 1);
            assertExists(where, itineraries, "an itinerary offered by at least two providers", it -> offers(it) >= 2);
            assertExists(where, itineraries, "an itinerary offered by all providers", it -> offers(it) == PROVIDER_COUNT);

            // Requirement 3.7: each defect kind is flagged and really has that defect
            assertExists(where, itineraries, "an invalid itinerary with a second leg departing before the first arrives",
                    it -> it.defect() == Defect.SECOND_LEG_BEFORE_FIRST_ARRIVAL && layover(it).isNegative());
            assertExists(where, itineraries, "an invalid itinerary with a layover shorter than 30 minutes",
                    it -> it.defect() == Defect.SHORT_LAYOVER
                            && !layover(it).isNegative() && layover(it).compareTo(SHORT_LAYOVER_LIMIT) < 0);
            assertExists(where, itineraries, "an invalid itinerary with mismatched connection airports",
                    it -> it.defect() == Defect.AIRPORT_MISMATCH
                            && !it.segments().get(0).destination().equals(it.segments().get(1).origin()));
        });
    }

    @ParameterizedTest(name = "Feature: 001_mock_provider_service, Property 3: Catalogue coverage invariants (prices) [{0}]")
    @MethodSource("cases")
    void sharedItinerariesHaveDifferentPricesOnEveryDay(Case c) {
        FlightCatalogue catalogue = CatalogueGenerator.generate(c.seed(), c.window());

        c.window().dates().forEach(day -> {
            List<CatalogueItinerary> itineraries = itinerariesOn(catalogue, day);
            String where = c + ", day=" + day;

            // Requirement 3.5: in every shared itinerary at least two providers differ in price
            List<String> sameAmounts = itineraries.stream()
                    .filter(it -> offers(it) >= 2)
                    .filter(it -> distinctAmounts(it) < 2)
                    .map(CatalogueItinerary::itineraryId)
                    .toList();
            assertTrue(sameAmounts.isEmpty(),
                    where + ": shared itineraries with identical prices in every provider: " + sameAmounts);

            // Requirement 3.6 with 3.5: an itinerary offered by all three has three different prices
            assertExists(where, itineraries, "an itinerary offered by all providers at pairwise different prices",
                    it -> offers(it) == PROVIDER_COUNT && distinctAmounts(it) == PROVIDER_COUNT);
        });
    }

    private static List<CatalogueItinerary> itinerariesOn(FlightCatalogue catalogue, LocalDate day) {
        return catalogue.itineraries().stream()
                .filter(it -> it.departureDate().equals(day))
                .toList();
    }

    private static int offers(CatalogueItinerary itinerary) {
        return itinerary.priceByProvider().size();
    }

    private static long distinctAmounts(CatalogueItinerary itinerary) {
        return itinerary.priceByProvider().values().stream().map(Money::amount).distinct().count();
    }

    /** Time between the first segment's arrival and the second segment's departure, on the schedule. */
    private static Duration layover(CatalogueItinerary itinerary) {
        Segment first = itinerary.segments().get(0);
        Segment second = itinerary.segments().get(1);
        return Duration.between(first.arrival(), second.departure());
    }

    private static void assertExists(String where, List<CatalogueItinerary> itineraries, String description,
                                     Predicate<CatalogueItinerary> condition) {
        assertTrue(itineraries.stream().anyMatch(condition), where + ": no " + description);
    }
}
