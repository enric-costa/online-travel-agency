package com.ota.mock.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Feature: 005_configurable_mock_volume, Property 3: Coverage from ten itineraries upwards.
 *
 * <p>For any seed, window and {@link DailyVolume} with {@code min >= 10}, every Catalogue Day
 * satisfies the spec 001 coverage rules, checked by the same {@link CatalogueCoverageRules} as the
 * legacy coverage test.
 *
 * <p>Validates: Requirements 2.6
 */
class CatalogueSizedCoveragePropertyTest {

    private static final int CASES = 150;
    private static final long SEED_OF_SEEDS = 20260505L;
    private static final int MIN_FOR_COVERAGE = 10;

    /** Seed, window of 1 to 5 days and volume; the string form is used in test names and messages. */
    record Case(long seed, CatalogueWindow window, DailyVolume volume) {
        @Override
        public String toString() {
            return "seed=" + seed + ", window=" + window.startDate() + "+" + window.days() + "d, volume="
                    + volume.min() + ".." + volume.max();
        }
    }

    /** Fixed seeds so a failure is reproducible; the first cases pin the boundary of exactly ten. */
    static Stream<Case> cases() {
        SplittableRandom random = new SplittableRandom(SEED_OF_SEEDS);
        LongStream seeds = LongStream.concat(
                LongStream.of(42L, 0L, -1L, Long.MAX_VALUE, Long.MIN_VALUE),
                LongStream.generate(random::nextLong).limit(CASES - 5L));
        return seeds.boxed().map(seed -> new Case(seed, window(random), volume(seed, random)));
    }

    private static CatalogueWindow window(SplittableRandom random) {
        LocalDate start = LocalDate.of(2026, 1, 1).plusDays(random.nextInt(730));
        return new CatalogueWindow(start, 1 + random.nextInt(5));
    }

    private static DailyVolume volume(long seed, SplittableRandom random) {
        if (seed == 42L) {
            return new DailyVolume(MIN_FOR_COVERAGE, MIN_FOR_COVERAGE);
        }
        if (seed == 0L) {
            return new DailyVolume(MIN_FOR_COVERAGE, MIN_FOR_COVERAGE + 1);
        }
        int min = random.nextInt(4) == 0
                ? MIN_FOR_COVERAGE
                : MIN_FOR_COVERAGE + random.nextInt(1991);
        int max = min + (random.nextBoolean() ? 0 : random.nextInt(2001 - Math.min(min, 2000)));
        return new DailyVolume(min, max);
    }

    @ParameterizedTest(name = "Feature: 005_configurable_mock_volume, Property 3: Coverage from ten itineraries upwards [{0}]")
    @MethodSource("cases")
    void everyDayCoversEveryRequiredKind(Case c) {
        FlightCatalogue catalogue = CatalogueGenerator.generate(c.seed(), c.window(), c.volume());

        c.window().dates().forEach(day -> {
            List<CatalogueItinerary> itineraries = CatalogueCoverageRules.itinerariesOn(catalogue, day);
            String where = c + ", day=" + day;
            CatalogueCoverageRules.assertKindsCovered(where, itineraries);
            CatalogueCoverageRules.assertPricesCovered(where, itineraries);
        });
    }
}
