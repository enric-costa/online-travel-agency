package com.ota.mock.domain;

import java.time.LocalDate;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Property 2: for any seed and window, 5 to 10 airports and 200 to 999 flights on every Catalogue Day. */
class CatalogueSizePropertyTest {

    private static final int CASES = 200;
    private static final int MIN_AIRPORTS = 5;
    private static final int MAX_AIRPORTS = 10;
    private static final int MIN_FLIGHTS = 200;
    private static final int MAX_FLIGHTS = 999;

    /** A seed and a Catalogue Window of 1 to 3 days; the string form is used in test names and messages. */
    record Case(long seed, CatalogueWindow window) {
        @Override
        public String toString() {
            return "seed=" + seed + ", window=" + window.startDate() + "+" + window.days() + "d";
        }
    }

    /** Edge-case seeds first, then a fixed pseudo-random sequence so runs are reproducible. */
    static Stream<Case> cases() {
        SplittableRandom random = new SplittableRandom(20260101L);
        Stream<Long> edges = Stream.of(0L, 1L, -1L, 42L, Long.MAX_VALUE, Long.MIN_VALUE);
        Stream<Long> randoms = LongStream.generate(random::nextLong).limit(CASES).boxed();
        return Stream.concat(edges, randoms).map(seed -> new Case(seed, window(random)));
    }

    private static CatalogueWindow window(SplittableRandom random) {
        LocalDate start = LocalDate.of(2026, 1, 1).plusDays(random.nextInt(730));
        return new CatalogueWindow(start, 1 + random.nextInt(3));
    }

    /**
     * Feature: 001_mock_provider_service, Property 2: Catalogue size bounds
     * <p><b>Validates: Requirements 3.1</b>
     */
    @ParameterizedTest(name = "Feature: 001_mock_provider_service, Property 2: Catalogue size bounds [{0}]")
    @MethodSource("cases")
    void catalogueSizeIsWithinBounds(Case c) {
        FlightCatalogue catalogue = CatalogueGenerator.generate(c.seed(), c.window());

        int airports = catalogue.airports().size();
        assertTrue(airports >= MIN_AIRPORTS && airports <= MAX_AIRPORTS,
                c + ": airport count " + airports + " not in [" + MIN_AIRPORTS + ", " + MAX_AIRPORTS + "]");

        c.window().dates().forEach(day -> {
            int flights = catalogue.flightCountOn(day);
            assertTrue(flights >= MIN_FLIGHTS && flights <= MAX_FLIGHTS,
                    c + ", day=" + day + ": flight count " + flights + " not in ["
                            + MIN_FLIGHTS + ", " + MAX_FLIGHTS + "]");
        });
    }
}
