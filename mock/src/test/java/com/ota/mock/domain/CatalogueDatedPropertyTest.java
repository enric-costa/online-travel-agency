package com.ota.mock.domain;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Property 13: the catalogue is dated, not a repeated schedule. */
class CatalogueDatedPropertyTest {

    private static final DailyVolume VOLUME = new DailyVolume(10, 60);

    private static final int CASES = 200;

    /** A flight identity that ignores the date: flight numbers recur across days by design. */
    private record FlightKey(String carrierCode, String flightNumber, String origin,
                             String destination, LocalTime departureTimeUtc) {
        static FlightKey of(Segment segment) {
            return new FlightKey(segment.carrierCode(), segment.flightNumber(), segment.origin(),
                    segment.destination(),
                    segment.departure().atZone(ZoneOffset.UTC).toLocalTime());
        }
    }

    private record Case(long seed, CatalogueWindow window) {
        @Override
        public String toString() {
            return "seed=" + seed + ", start=" + window.startDate() + ", days=" + window.days();
        }
    }

    /** Edge-case seeds first, then a fixed pseudo-random sequence so runs are reproducible. */
    static Stream<Case> cases() {
        SplittableRandom random = new SplittableRandom(20260113L);
        Stream<Long> edges = Stream.of(0L, 1L, -1L, 42L, Long.MAX_VALUE, Long.MIN_VALUE);
        Stream<Long> seeds = Stream.concat(edges,
                LongStream.generate(random::nextLong).limit(CASES).boxed());
        return seeds.map(seed -> new Case(seed, new CatalogueWindow(
                LocalDate.of(2026, 1, 1).plusDays(random.nextInt(-400, 800)),
                1 + random.nextInt(3))));
    }

    /**
     * Feature: 001_mock_provider_service, Property 13: The catalogue is dated, not a repeated schedule
     * <p><b>Validates: Requirements 3.11, 3.12</b>
     */
    @ParameterizedTest(name = "Feature: 001_mock_provider_service, Property 13: "
            + "The catalogue is dated, not a repeated schedule [{0}]")
    @MethodSource("cases")
    void catalogueIsDatedAndDaysDiffer(Case testCase) {
        CatalogueWindow window = testCase.window();
        FlightCatalogue catalogue = CatalogueGenerator.generate(testCase.seed(), window, VOLUME);

        catalogue.itineraries().forEach(itinerary -> assertTrue(
                window.contains(itinerary.departureDate()),
                testCase + ": itinerary " + itinerary.itineraryId() + " departs on "
                        + itinerary.departureDate() + ", not a Catalogue Day"));

        if (window.days() >= 2) {
            List<Set<FlightKey>> flightSets = window.dates().stream()
                    .map(date -> flightsDepartingOn(catalogue, date))
                    .toList();
            long distinctSets = flightSets.stream().distinct().count();
            assertTrue(distinctSets >= 2,
                    testCase + ": all " + window.days() + " Catalogue Days have the same flight set");
        }
    }

    private static Set<FlightKey> flightsDepartingOn(FlightCatalogue catalogue, LocalDate date) {
        return catalogue.itineraries().stream()
                .flatMap(itinerary -> itinerary.segments().stream())
                .filter(segment -> segment.departure().atZone(ZoneOffset.UTC).toLocalDate().equals(date))
                .map(FlightKey::of)
                .collect(Collectors.toSet());
    }
}
