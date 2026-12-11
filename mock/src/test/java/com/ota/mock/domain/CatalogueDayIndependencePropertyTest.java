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

class CatalogueDayIndependencePropertyTest {

    private static final DailyVolume VOLUME = new DailyVolume(10, 60);

    private static final long MASTER_SEED = 20240614L;
    private static final int CASES = 120;
    private static final LocalDate EARLIEST = LocalDate.of(2026, 1, 1);

    /** Where the checked date sits inside the longer window. */
    enum Position { FIRST, MIDDLE, LAST }

    record DayCase(long seed, LocalDate date, int windowDays, Position position) {
        CatalogueWindow longWindow() {
            int offset = switch (position) {
                case FIRST -> 0;
                case MIDDLE -> windowDays / 2;
                case LAST -> windowDays - 1;
            };
            return new CatalogueWindow(date.minusDays(offset), windowDays);
        }

        @Override
        public String toString() {
            return "seed=" + seed + ", date=" + date + ", window=" + longWindow().startDate()
                    + "+" + windowDays + "d (" + position + ")";
        }
    }

    /** Reproducible cases; windows are mostly up to 7 days, with a few up to 31. */
    static Stream<DayCase> cases() {
        SplittableRandom random = new SplittableRandom(MASTER_SEED);
        Position[] positions = Position.values();
        return IntStream.range(0, CASES).mapToObj(i -> {
            long seed = i == 0 ? 0L : i == 1 ? Long.MIN_VALUE : random.nextLong();
            LocalDate date = EARLIEST.plusDays(random.nextInt(365));
            int windowDays = i % 20 == 19 ? 8 + random.nextInt(24) : 2 + random.nextInt(6);
            return new DayCase(seed, date, windowDays, positions[i % positions.length]);
        });
    }

    // Feature: 001_mock_provider_service, Property 14: A day does not depend on the rest of the window
    // Validates: Requirements 3.2, 3.12
    @ParameterizedTest(name = "Feature: 001_mock_provider_service, Property 14: A day does not depend on the rest of the window [{0}]")
    @MethodSource("cases")
    void aDayIsTheSameInOneDayAndLongerWindows(DayCase c) {
        List<CatalogueItinerary> alone = departingOn(
                CatalogueGenerator.generate(c.seed(), new CatalogueWindow(c.date(), 1), VOLUME), c.date());
        List<CatalogueItinerary> inside = departingOn(
                CatalogueGenerator.generate(c.seed(), c.longWindow(), VOLUME), c.date());

        assertThat(alone)
                .as("one-day window must produce itineraries for %s", c)
                .isNotEmpty();
        assertThat(inside)
                .as("itineraries departing on %s must equal those of the one-day window [%s]", c.date(), c)
                .isEqualTo(alone);
    }

    private static List<CatalogueItinerary> departingOn(FlightCatalogue catalogue, LocalDate date) {
        return catalogue.itineraries().stream()
                .filter(itinerary -> itinerary.segments().get(0).departure()
                        .atZone(ZoneOffset.UTC).toLocalDate().equals(date))
                .toList();
    }
}
