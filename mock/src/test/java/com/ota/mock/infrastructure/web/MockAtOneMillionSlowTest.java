package com.ota.mock.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import com.ota.mock.domain.CatalogueItinerary;
import com.ota.mock.domain.FlightCatalogue;
import com.ota.mock.domain.ProviderId;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Slow volume test (spec 016, requirements 3.1 and 3.2): a Mock at 1,000,000 itineraries per day answers a
 * route and date search with only the itineraries of that route and date, and does so inside the Mock heap of
 * {@code presets/volume-1m.env}. Run with {@code mvn test -Pslow}, which forks the JVM with that heap.
 */
@Tag("slow")
@SpringBootTest(properties = {"mock.provider-id=ALPHA", "mock.format=JSON", "mock.seed=42",
        "mock.start-date=2026-12-12", "mock.days=1",
        "mock.min-itineraries-per-day=1000000", "mock.max-itineraries-per-day=1000000"})
@AutoConfigureMockMvc
class MockAtOneMillionSlowTest {

    private static final Path PRESET = Path.of("..", "presets", "volume-1m.env");
    private static final LocalDate DATE = LocalDate.of(2026, 12, 12);
    private static final long MIB = 1024L * 1024L;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    FlightCatalogue catalogue;

    @Test
    void runsWithinTheMockHeapOfTheOneMillionPreset() throws IOException {
        assertThat(Runtime.getRuntime().maxMemory() / MIB)
                .as("heap of the test JVM, from -Xmx in %s (run with -Pslow)", PRESET)
                .isLessThanOrEqualTo(presetHeapMib() + 64);
    }

    @Test
    void routeAndDateSearchReturnsOnlyThoseItinerariesWithoutRunningOutOfMemory() throws Exception {
        assertThat(catalogue.itineraries().size()).isGreaterThanOrEqualTo(1_000_000);
        CatalogueItinerary known = catalogue.itineraries().stream()
                .filter(itinerary -> itinerary.priceByProvider().containsKey(ProviderId.ALPHA))
                .filter(itinerary -> !itinerary.segments().isEmpty())
                .findFirst()
                .orElseThrow();
        String origin = known.segments().getFirst().origin();
        String destination = known.segments().getLast().destination();
        Set<String> expected = catalogue.itineraries().stream()
                .filter(itinerary -> itinerary.priceByProvider().containsKey(ProviderId.ALPHA))
                .filter(itinerary -> !itinerary.segments().isEmpty())
                .filter(itinerary -> itinerary.departureDate().equals(DATE))
                .filter(itinerary -> itinerary.segments().getFirst().origin().equals(origin))
                .filter(itinerary -> itinerary.segments().getLast().destination().equals(destination))
                .map(itinerary -> "ALPHA-" + itinerary.itineraryId())
                .collect(Collectors.toSet());

        String body = mockMvc.perform(get("/itineraries")
                        .param("origin", origin).param("destination", destination).param("date", DATE.toString()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        Set<String> returned = StreamSupport.stream(JsonMapper.builder().build().readTree(body).spliterator(), false)
                .map((JsonNode offer) -> offer.get("id").asString())
                .collect(Collectors.toSet());
        assertThat(expected).isNotEmpty();
        assertThat(returned).isEqualTo(expected);
        assertThat(returned.size()).as("only a route's share of the day, not the whole catalogue").isLessThan(catalogue.itineraries().size() / 10);
    }

    /** The {@code -Xmx} of {@code MOCK_JAVA_OPTS} in the 1m preset, in MiB. */
    private static long presetHeapMib() throws IOException {
        String options = Files.readAllLines(PRESET).stream()
                .filter(line -> line.startsWith("MOCK_JAVA_OPTS="))
                .findFirst()
                .orElseThrow();
        Matcher heap = Pattern.compile("-Xmx(\\d+)([mMgG])").matcher(options);
        if (!heap.find()) {
            throw new IllegalStateException("no -Xmx in " + options);
        }
        long size = Long.parseLong(heap.group(1));
        return heap.group(2).equalsIgnoreCase("g") ? size * 1024 : size;
    }
}
