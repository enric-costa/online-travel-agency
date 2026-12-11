package com.ota.mock.domain;

import java.time.LocalDate;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class CatalogueDeterminismPropertyTest {

    private static final DailyVolume VOLUME = new DailyVolume(10, 60);

    private static final long MASTER_SEED = 20240601L;
    private static final int RANDOM_CASES = 120;

    /** A seed and a Catalogue Window of 1 to 3 days; the string form is used in test names and messages. */
    record Case(long seed, CatalogueWindow window) {
        @Override
        public String toString() {
            return "seed=" + seed + ", window=" + window.startDate() + "+" + window.days() + "d";
        }
    }

    /** Edge-case seeds plus a reproducible stream of pseudo-random seeds (at least 100 cases). */
    static Stream<Case> cases() {
        SplittableRandom random = new SplittableRandom(MASTER_SEED);
        Stream<Long> edges = Stream.of(0L, 1L, -1L, 42L, Long.MAX_VALUE, Long.MIN_VALUE);
        Stream<Long> randoms = LongStream.generate(random::nextLong).limit(RANDOM_CASES).boxed();
        return Stream.concat(edges, randoms).map(seed -> new Case(seed, window(random)));
    }

    private static CatalogueWindow window(SplittableRandom random) {
        LocalDate start = LocalDate.of(2026, 1, 1).plusDays(random.nextInt(730));
        return new CatalogueWindow(start, 1 + random.nextInt(3));
    }

    // Feature: 001_mock_provider_service, Property 1: Catalogue generation is deterministic
    // Validates: Requirements 3.2, 3.10
    @ParameterizedTest(name = "Feature: 001_mock_provider_service, Property 1: Catalogue generation is deterministic [{0}]")
    @MethodSource("cases")
    void generatingTwiceWithTheSameSeedAndWindowGivesEqualCatalogues(Case c) {
        FlightCatalogue first = CatalogueGenerator.generate(c.seed(), c.window(), VOLUME);
        FlightCatalogue second = CatalogueGenerator.generate(c.seed(), c.window(), VOLUME);

        assertThat(second)
                .as("catalogue generated twice from %s must be equal", c)
                .isEqualTo(first);
        assertThat(second.hashCode())
                .as("hashCode of catalogues generated twice from %s must match", c)
                .isEqualTo(first.hashCode());
    }
}
