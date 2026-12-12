package com.ota.mock.domain;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toSet;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Property 7: from ten itineraries a day every day holds each of the six invalid defect kinds; below ten, none. */
class CatalogueDefectCoveragePropertyTest {

    private static final int CASES = 150;
    private static final long SEED_OF_SEEDS = 20260601L;
    private static final int MIN_COVERAGE_COUNT = 10;
    private static final Set<Defect> INVALID_KINDS = EnumSet.complementOf(EnumSet.of(Defect.NONE));

    /** A seed, a window of 1 to 5 days and a fixed daily count; the string form names the test and messages. */
    record Case(long seed, CatalogueWindow window, int dailyCount) {
        @Override
        public String toString() {
            return "seed=" + seed + ", window=" + window.startDate() + "+" + window.days() + "d, dailyCount="
                    + dailyCount;
        }
    }

    /** Fixed pseudo-random sequence; the first cases pin the boundary at 9 and 10. */
    static Stream<Case> cases() {
        SplittableRandom random = new SplittableRandom(SEED_OF_SEEDS);
        return LongStream.generate(random::nextLong).limit(CASES).boxed()
                .map(seed -> new Case(seed, window(random), dailyCount(random)));
    }

    private static CatalogueWindow window(SplittableRandom random) {
        LocalDate start = LocalDate.of(2026, 1, 1).plusDays(random.nextInt(730));
        return new CatalogueWindow(start, 1 + random.nextInt(5));
    }

    /** Half of the cases fall below ten, half at ten or more, with 9 and 10 over-represented. */
    private static int dailyCount(SplittableRandom random) {
        int roll = random.nextInt(10);
        if (roll == 0) {
            return MIN_COVERAGE_COUNT - 1;
        }
        if (roll == 1) {
            return MIN_COVERAGE_COUNT;
        }
        return random.nextBoolean() ? 1 + random.nextInt(MIN_COVERAGE_COUNT - 1)
                : MIN_COVERAGE_COUNT + random.nextInt(191);
    }

    /**
     * Feature: 008_itinerary_validation, Property 7: The mock covers each defect kind from ten itineraries a day
     * <p><b>Validates: Requirements 8.3, 8.4</b>
     */
    @ParameterizedTest(name = "Feature: 008_itinerary_validation, Property 7: The mock covers each defect kind from ten itineraries a day [{0}]")
    @MethodSource("cases")
    void eachDayCoversEveryDefectKindFromTen(Case c) {
        FlightCatalogue catalogue = CatalogueGenerator.generate(c.seed(), c.window(),
                new DailyVolume(c.dailyCount(), c.dailyCount()));

        Map<LocalDate, Set<Defect>> defectsByDay = catalogue.itineraries().stream()
                .collect(groupingBy(CatalogueItinerary::departureDate,
                        mapping(CatalogueItinerary::defect, toSet())));

        c.window().dates().forEach(day -> {
            Set<Defect> invalid = EnumSet.noneOf(Defect.class);
            defectsByDay.getOrDefault(day, Set.of()).stream()
                    .filter(d -> d != Defect.NONE).forEach(invalid::add);
            String where = c + ", day=" + day;
            if (c.dailyCount() >= MIN_COVERAGE_COUNT) {
                assertEquals(INVALID_KINDS, invalid, where + ": invalid kinds present " + invalid);
            } else {
                assertTrue(invalid.isEmpty(), where + ": invalid kinds on a day below ten: " + invalid);
            }
        });
    }
}
