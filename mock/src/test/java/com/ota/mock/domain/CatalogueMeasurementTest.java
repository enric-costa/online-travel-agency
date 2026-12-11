package com.ota.mock.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * On-demand measurement of the largest allowed volume (1,000,000 itineraries in one day).
 * Skipped unless run with {@code -Dmock.measure=true}; the figures are printed, not asserted.
 */
@EnabledIfSystemProperty(named = "mock.measure", matches = "true")
class CatalogueMeasurementTest {

    @Test
    void measuresGenerationTimeAndHeapForOneMillionItinerariesInOneDay() {
        long generationStart = System.nanoTime();
        FlightCatalogue catalogue = CatalogueGenerator.generate(
                42, new CatalogueWindow(LocalDate.of(2026, 1, 1), 1),
                new DailyVolume(1_000_000, 1_000_000));
        Duration generation = Duration.ofNanos(System.nanoTime() - generationStart);

        long searchStart = System.nanoTime();
        FlightSearch search = new FlightSearch(catalogue);
        Duration searchBuild = Duration.ofNanos(System.nanoTime() - searchStart);

        System.gc();
        Runtime runtime = Runtime.getRuntime();
        long usedBytes = runtime.totalMemory() - runtime.freeMemory();

        System.out.printf("MEASURE generation=%d ms, flightSearchConstruction=%d ms, itineraries=%d, "
                        + "usedHeapAfterGc=%d MiB, maxHeap=%d MiB%n",
                generation.toMillis(), searchBuild.toMillis(), catalogue.itineraries().size(),
                usedBytes / (1024 * 1024), runtime.maxMemory() / (1024 * 1024));

        assertEquals(1_000_000, catalogue.itineraries().size());
        // Keep both structures reachable until after the heap reading.
        java.util.Objects.requireNonNull(search);
    }
}
