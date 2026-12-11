package com.ota.mock.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class SizedGenerationDeterminismPropertyTest {

    private static final long MASTER_SEED = 20240705L;
    private static final int CASES = 150;
    private static final LocalDate EARLIEST = LocalDate.of(2026, 1, 1);

    /** A seed, a volume and two windows of 1 to 10 days that share the date {@code shared}. */
    record Case(long seed, DailyVolume volume, CatalogueWindow first, CatalogueWindow second, LocalDate shared) {
        @Override
        public String toString() {
            return "seed=" + seed + ", volume=" + volume.min() + ".." + volume.max()
                    + ", windowA=" + first.startDate() + "+" + first.days() + "d"
                    + ", windowB=" + second.startDate() + "+" + second.days() + "d"
                    + ", shared=" + shared;
        }
    }

    /** Reproducible cases; volumes are mostly small, with a few up to 2000. */
    static Stream<Case> cases() {
        SplittableRandom random = new SplittableRandom(MASTER_SEED);
        return IntStream.range(0, CASES).mapToObj(i -> {
            long seed = i == 0 ? 0L : i == 1 ? Long.MIN_VALUE : random.nextLong();
            int upper = i % 15 == 14 ? 2000 : 40;
            int min = 1 + random.nextInt(upper);
            int max = min + random.nextInt(upper - min + 1);
            LocalDate start = EARLIEST.plusDays(random.nextInt(365));
            int firstDays = 1 + random.nextInt(10);
            LocalDate shared = start.plusDays(random.nextInt(firstDays));
            int secondDays = 1 + random.nextInt(10);
            LocalDate secondStart = shared.minusDays(random.nextInt(secondDays));
            return new Case(seed, new DailyVolume(min, max),
                    new CatalogueWindow(start, firstDays),
                    new CatalogueWindow(secondStart, secondDays), shared);
        });
    }

    // Feature: 005_configurable_mock_volume, Property 5: Sized generation is deterministic and window-independent
    // Validates: Requirements 3.1, 3.2, 3.3
    @ParameterizedTest(name = "Feature: 005_configurable_mock_volume, Property 5: Sized generation is deterministic and window-independent [{0}]")
    @MethodSource("cases")
    void sizedGenerationIsDeterministicAndTheSharedDateIsWindowIndependent(Case c) {
        FlightCatalogue first = CatalogueGenerator.generate(c.seed(), c.first(), c.volume());
        FlightCatalogue again = CatalogueGenerator.generate(c.seed(), c.first(), c.volume());
        FlightCatalogue second = CatalogueGenerator.generate(c.seed(), c.second(), c.volume());

        assertThat(again)
                .as("catalogue generated twice from %s must be equal", c)
                .isEqualTo(first);
        assertThat(again.hashCode())
                .as("hashCode of catalogues generated twice from %s must match", c)
                .isEqualTo(first.hashCode());

        List<CatalogueItinerary> inFirst = departingOn(first, c.shared());
        assertThat(inFirst)
                .as("window A must hold itineraries on the shared date [%s]", c)
                .isNotEmpty();
        assertThat(departingOn(second, c.shared()))
                .as("itineraries departing on %s must be equal in both windows [%s]", c.shared(), c)
                .isEqualTo(inFirst);
    }

    private static List<CatalogueItinerary> departingOn(FlightCatalogue catalogue, LocalDate date) {
        return catalogue.itineraries().stream()
                .filter(itinerary -> itinerary.segments().get(0).departure()
                        .atZone(ZoneOffset.UTC).toLocalDate().equals(date))
                .toList();
    }
}
