package com.ota.infrastructure.web;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.ota.domain.FlightProvider;
import com.ota.domain.FlightSearch;
import com.ota.domain.Markup;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.SearchFlights;

class SearchRequestForwardingPropertyTest {

    private static final int CASES = 150;

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 1.2, 1.3, 1.4</b>
     */
    @DisplayName("Feature: 004_basic_search_api, Property 1: Valid requests are forwarded once and normalised")
    @ParameterizedTest(name = "Feature: 004_basic_search_api, Property 1: Valid requests are forwarded once and "
            + "normalised [seed={0}]")
    @MethodSource("seeds")
    void validRequestsAreForwardedOnceAndNormalised(long seed) throws Exception {
        Random random = new Random(seed);
        String origin = randomCode(random);
        String destination;
        do {
            destination = randomCode(random);
        } while (destination.equalsIgnoreCase(origin));
        LocalDate date = LocalDate.of(1990, 1, 1).plusDays(random.nextInt(365 * 60));

        List<FlightSearch> received = new CopyOnWriteArrayList<>();
        FlightProvider recording = new FlightProvider() {
            @Override
            public ProviderId id() {
                return ProviderId.ALPHA;
            }

            @Override
            public List<ProviderOffer> search(FlightSearch search) {
                received.add(search);
                return List.of();
            }
        };

        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        try {
            SearchFlights searchFlights = new SearchFlights(List.of(recording), executor, Duration.ofSeconds(5),
                    com.ota.domain.TestPolicies.markup(new Markup(java.math.BigDecimal.ZERO)),
                    com.ota.domain.TestValidators.acceptAll(), com.ota.domain.TestPolicies.noSurcharge());
            MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new ItinerariesController(new com.ota.domain.UnpagedFlightSearch(searchFlights), new CursorCodec("test-secret"))).build();

            mockMvc.perform(get("/api/itineraries")
                            .param("origin", origin)
                            .param("destination", destination)
                            .param("date", date.toString()))
                    .andExpect(status().isOk());
        } finally {
            executor.shutdown();
        }

        assertThat(received)
                .as("forwarded searches for seed %d (origin=%s, destination=%s, date=%s)",
                        seed, origin, destination, date)
                .containsExactly(new FlightSearch(
                        origin.toUpperCase(Locale.ROOT), destination.toUpperCase(Locale.ROOT), date));
        assertThat(received.getFirst().origin()).as("seed %d", seed).isEqualTo(origin.toUpperCase(Locale.ROOT));
        assertThat(received.getFirst().destination()).as("seed %d", seed)
                .isEqualTo(destination.toUpperCase(Locale.ROOT));
    }

    private static String randomCode(Random random) {
        StringBuilder code = new StringBuilder(3);
        for (int i = 0; i < 3; i++) {
            char letter = (char) ('a' + random.nextInt(26));
            code.append(random.nextBoolean() ? Character.toUpperCase(letter) : letter);
        }
        return code.toString();
    }
}
