package com.ota.mock.domain;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static java.util.stream.Collectors.groupingBy;

/** Property 2: every provider serves, on every Catalogue Day, a count inside the range; the day has a valid direct, and no invalid itinerary while its pool is under 10 or all six defect kinds from 10. */
class CatalogueDailyCountPropertyTest {

    private static final int CASES = 150;
    private static final int MIN_COVERAGE_COUNT = 10;

    /** A seed, a window of 1 to 5 days and a daily volume; the string form names the test and messages. */
    record Case(long seed, CatalogueWindow window, DailyVolume volume) {
        @Override
        public String toString() {
            return "seed=" + seed + ", window=" + window.startDate() + "+" + window.days() + "d, volume="
                    + volume.min() + ".." + volume.max();
        }
    }

    /** A fixed pseudo-random sequence so runs are reproducible. */
    static Stream<Case> cases() {
        SplittableRandom random = new SplittableRandom(20260505L);
        return LongStream.generate(random::nextLong).limit(CASES).boxed()
                .map(seed -> new Case(seed, window(random), volume(random)));
    }

    private static CatalogueWindow window(SplittableRandom random) {
        LocalDate start = LocalDate.of(2026, 1, 1).plusDays(random.nextInt(730));
        return new CatalogueWindow(start, 1 + random.nextInt(5));
    }

    /** Weighted towards small counts and equal bounds; a few ranges reach 20,000. */
    private static DailyVolume volume(SplittableRandom random) {
        int roll = random.nextInt(100);
        if (roll < 25) {
            int count = 1 + random.nextInt(30);
            return new DailyVolume(count, count);
        }
        if (roll < 55) {
            int min = 1 + random.nextInt(15);
            return new DailyVolume(min, min + random.nextInt(15));
        }
        if (roll < 90) {
            int min = 1 + random.nextInt(1000);
            return new DailyVolume(min, Math.min(2000, min + random.nextInt(1001)));
        }
        int min = 1 + random.nextInt(10_000);
        return new DailyVolume(min, Math.min(20_000, min + random.nextInt(10_001)));
    }

    /**
     * Feature: 005_configurable_mock_volume, Property 2: Each provider serves a count inside the range each day
     * <p><b>Validates: Requirements 2.1, 2.2, 2.4, 2.5, 2.7</b>
     */
    @ParameterizedTest(name = "Feature: 005_configurable_mock_volume, Property 2: Each provider serves a count inside the range each day [{0}]")
    @MethodSource("cases")
    void eachDayHoldsACountInsideTheRange(Case c) {
        FlightCatalogue catalogue = CatalogueGenerator.generate(c.seed(), c.window(), c.volume());

        Map<LocalDate, List<CatalogueItinerary>> byDay = catalogue.itineraries().stream()
                .collect(groupingBy(CatalogueItinerary::departureDate));

        assertTrue(c.window().dates().containsAll(byDay.keySet()),
                c + ": itineraries on dates outside the window: " + byDay.keySet());

        c.window().dates().forEach(day -> {
            List<CatalogueItinerary> itineraries = byDay.getOrDefault(day, List.of());
            int count = itineraries.size();
            for (ProviderId provider : ProviderId.values()) {
                long served = itineraries.stream().filter(i -> i.priceByProvider().containsKey(provider)).count();
                assertTrue(served >= c.volume().min() && served <= c.volume().max(),
                        c + ", day=" + day + ": " + provider + " serves " + served + " not in ["
                                + c.volume().min() + ", " + c.volume().max() + "]");
            }

            assertTrue(itineraries.stream().anyMatch(i -> i.defect() == Defect.NONE && i.segments().size() == 1),
                    c + ", day=" + day + ": no valid direct itinerary among " + count);

            if (count < MIN_COVERAGE_COUNT) {
                assertTrue(itineraries.stream().allMatch(i -> i.defect() == Defect.NONE),
                        c + ", day=" + day + ": invalid itinerary on a day with only " + count);
            } else {
                List<Defect> present = itineraries.stream().map(CatalogueItinerary::defect)
                        .filter(d -> d != Defect.NONE).distinct().toList();
                assertTrue(present.containsAll(EnumSet.complementOf(EnumSet.of(Defect.NONE))),
                        c + ", day=" + day + ": defect kinds present " + present + " out of six");
            }
        });
    }
}
