package com.ota.mock.domain;

import java.time.Duration;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

/**
 * Feature: 005_configurable_mock_volume, generation time example.
 *
 * <p>Validates: Requirements 4.1
 */
class CatalogueGenerationTimeTest {

    private static final Duration LIMIT = Duration.ofSeconds(10);

    @Test
    void generatesThirtyOneDaysOfTwoThousandItinerariesInUnderTenSeconds() {
        CatalogueWindow window = new CatalogueWindow(LocalDate.of(2026, 1, 1), 31);

        long start = System.nanoTime();
        FlightCatalogue catalogue = CatalogueGenerator.generate(42, window, new DailyVolume(2000, 2000));
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        System.out.printf("Generated %d itineraries (31 x 2000) in %d ms%n",
                catalogue.itineraries().size(), elapsed.toMillis());

        for (ProviderId provider : ProviderId.values()) {
            long served = catalogue.itineraries().stream().filter(i -> i.priceByProvider().containsKey(provider)).count();
            assertEquals(31 * 2000, served);
        }
        assertTrue(elapsed.compareTo(LIMIT) < 0, "generation took " + elapsed.toMillis() + " ms");
    }
}
