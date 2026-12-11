package com.ota.mock.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class CatalogueFlightNumberPropertyTest {

    private static final long MASTER_SEED = 20240706L;
    private static final int CASES = 150;
    private static final LocalDate EARLIEST = LocalDate.of(2026, 1, 1);

    /** A seed, a window of 1 to 5 days and a daily volume. */
    record Case(long seed, CatalogueWindow window, DailyVolume volume) {
        @Override
        public String toString() {
            return "seed=" + seed + ", window=" + window.startDate() + "+" + window.days() + "d"
                    + ", volume=" + volume.min() + ".." + volume.max();
        }
    }

    /** Reproducible cases; volumes mostly up to 2000, a few up to 20,000 so numbers pass four digits. */
    static Stream<Case> cases() {
        SplittableRandom random = new SplittableRandom(MASTER_SEED);
        return IntStream.range(0, CASES).mapToObj(i -> {
            long seed = i == 0 ? 0L : i == 1 ? Long.MIN_VALUE : random.nextLong();
            int upper = i % 30 == 29 ? 20_000 : 2000;
            int min = 1 + random.nextInt(upper);
            int max = min + random.nextInt(upper - min + 1);
            LocalDate start = EARLIEST.plusDays(random.nextInt(365));
            int days = 1 + random.nextInt(5);
            return new Case(seed, new CatalogueWindow(start, days), new DailyVolume(min, max));
        });
    }

    // Feature: 005_configurable_mock_volume, Property 6: Flight numbers identify flights within a day
    // Validates: Requirements 4.2
    @ParameterizedTest(name = "Feature: 005_configurable_mock_volume, Property 6: Flight numbers identify flights within a day [{0}]")
    @MethodSource("cases")
    void sameFlightNumberOnTheSameDayIsTheSameSegmentAndNumbersAreWellFormed(Case c) {
        FlightCatalogue catalogue = CatalogueGenerator.generate(c.seed(), c.window(), c.volume());

        Map<LocalDate, Map<String, Segment>> byDay = new HashMap<>();
        catalogue.itineraries().forEach(itinerary -> {
            Map<String, Segment> day = byDay.computeIfAbsent(itinerary.departureDate(), d -> new HashMap<>());
            itinerary.segments().forEach(segment -> {
                assertThat(segment.flightNumber())
                        .as("flight number of %s in %s [%s]", segment, itinerary.itineraryId(), c)
                        .matches(java.util.regex.Pattern.quote(segment.carrierCode()) + "\\d+");
                Segment previous = day.putIfAbsent(segment.flightNumber(), segment);
                if (previous != null) {
                    assertThat(segment)
                            .as("flight number %s on %s must identify one segment, in %s [%s]",
                                    segment.flightNumber(), itinerary.departureDate(),
                                    itinerary.itineraryId(), c)
                            .isEqualTo(previous);
                }
            });
        });
        assertThat(byDay).as("catalogue days with itineraries [%s]", c).isNotEmpty();
    }
}
