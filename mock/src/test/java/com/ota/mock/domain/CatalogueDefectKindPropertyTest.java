package com.ota.mock.domain;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.ota.mock.domain.ItineraryRuleChecker.Rule;

/**
 * Feature: 008_itinerary_validation, Property 8: Mock itineraries match their defect kind.
 *
 * <p>For any seed and any daily count of 10 or more, the test-side {@link ItineraryRuleChecker}
 * reports the rule matching the {@link Defect} of every invalid itinerary, reports no rule for
 * every {@code Defect.NONE} itinerary, finds a layover of 45 minutes to 6 hours in every valid
 * connecting itinerary, and every invalid itinerary is offered by at least one provider.
 *
 * <p>**Validates: Requirements 8.5, 8.6, 8.7, 8.9**
 */
class CatalogueDefectKindPropertyTest {

    private static final int CASES = 150;
    private static final long SEED_OF_SEEDS = 20260508L;
    private static final int MIN_DAILY_COUNT = 10;
    private static final Duration MIN_VALID_LAYOVER = Duration.ofMinutes(45);
    private static final Duration MAX_VALID_LAYOVER = Duration.ofHours(6);

    /** Which rule each defect kind must break. */
    private static final Map<Defect, Rule> RULE_BY_DEFECT = Map.of(
            Defect.SECOND_LEG_BEFORE_FIRST_ARRIVAL, Rule.OVERLAPPING_SEGMENTS,
            Defect.SHORT_LAYOVER, Rule.LAYOVER_TOO_SHORT,
            Defect.AIRPORT_MISMATCH, Rule.BROKEN_ROUTE,
            Defect.LONG_LAYOVER, Rule.LAYOVER_TOO_LONG,
            Defect.ARRIVAL_BEFORE_DEPARTURE, Rule.ARRIVAL_NOT_AFTER_DEPARTURE,
            Defect.SAME_ORIGIN_AND_DESTINATION, Rule.SAME_ORIGIN_AND_DESTINATION);

    record Case(long seed, int dailyCount) {
        @Override
        public String toString() {
            return "seed=" + seed + ", dailyCount=" + dailyCount;
        }
    }

    static Stream<Case> cases() {
        SplittableRandom random = new SplittableRandom(SEED_OF_SEEDS);
        return LongStream.concat(
                        LongStream.of(42L, 0L, -1L, Long.MAX_VALUE, Long.MIN_VALUE),
                        LongStream.generate(random::nextLong).limit(CASES - 5L))
                .boxed()
                .map(seed -> new Case(seed, MIN_DAILY_COUNT + (seed == 42L ? 0 : random.nextInt(191))));
    }

    @ParameterizedTest(name = "Feature: 008_itinerary_validation, Property 8: Mock itineraries match their defect kind [{0}]")
    @DisplayName("Feature: 008_itinerary_validation, Property 8: Mock itineraries match their defect kind")
    @MethodSource("cases")
    void itinerariesMatchTheirDefectKind(Case c) {
        FlightCatalogue catalogue = CatalogueGenerator.generate(c.seed(),
                new CatalogueWindow(LocalDate.of(2026, 6, 1), 2), new DailyVolume(c.dailyCount(), c.dailyCount()));

        assertFalse(catalogue.itineraries().isEmpty(), c + ": empty catalogue");
        catalogue.itineraries().forEach(it -> check(c, it));
    }

    private static void check(Case c, CatalogueItinerary it) {
        String where = c + ", itinerary=" + it.itineraryId() + ", defect=" + it.defect();
        List<Rule> violations = ItineraryRuleChecker.violations(it);

        if (it.defect() == Defect.NONE) {
            assertTrue(violations.isEmpty(), where + ": a valid itinerary breaks " + violations);
            if (it.segments().size() >= 2) {
                Duration layover = ItineraryRuleChecker.layover(it.segments().get(0), it.segments().get(1));
                assertTrue(layover.compareTo(MIN_VALID_LAYOVER) >= 0 && layover.compareTo(MAX_VALID_LAYOVER) <= 0,
                        where + ": layover " + layover + " outside 45 minutes to 6 hours");
            }
            return;
        }
        Rule expected = RULE_BY_DEFECT.get(it.defect());
        assertTrue(violations.contains(expected), where + ": expected " + expected + " but got " + violations);
        assertFalse(it.priceByProvider().isEmpty(), where + ": offered by no provider");
    }
}
