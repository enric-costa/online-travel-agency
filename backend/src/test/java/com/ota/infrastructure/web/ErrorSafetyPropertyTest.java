package com.ota.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

import com.ota.domain.FlightSearch;
import com.ota.domain.ProviderCommunicationException;
import com.ota.domain.ProviderId;
import com.ota.domain.SearchFlights;
import com.ota.domain.SearchInterruptedException;
import java.util.List;
import java.util.OptionalInt;
import java.util.Random;
import java.util.function.BiFunction;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Seeded property test: failure responses never expose exception messages, class names or stack traces. */
class ErrorSafetyPropertyTest {

    private static final int CASES = 150;
    private static final String ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final List<String> STACK_MARKERS =
            List.of("\\tat ", "\tat ", "Caused by", "stackTrace", "StackTrace", ".java:", "Exception");

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 2.10, 5.9, 6.1, 6.3</b>
     */
    @DisplayName("Feature: 004_basic_search_api, Property 5: Error responses never leak internals")
    @ParameterizedTest(name = "Feature: 004_basic_search_api, Property 5: Error responses never leak internals [seed={0}]")
    @MethodSource("seeds")
    void errorResponsesNeverLeakInternals(long seed) throws Exception {
        Random random = new Random(seed);
        String message = "msg" + token(random, 12 + random.nextInt(20));
        String causeMessage = "cause" + token(random, 12 + random.nextInt(20));
        RuntimeException cause = new IllegalStateException(causeMessage);

        SearchFlights searchFlights = mock(SearchFlights.class);
        MockMvc mockMvc = standaloneSetup(new ItinerariesController(new com.ota.domain.UnpagedFlightSearch(searchFlights), new CursorCodec("test-secret")))
                .setControllerAdvice(new ItinerariesExceptionHandler())
                .build();

        int scenario = random.nextInt(3);
        RuntimeException thrown = null;
        MvcResult result;
        int expectedStatus;
        switch (scenario) {
            case 0 -> {
                thrown = randomUnexpected(random, message, cause);
                when(searchFlights.search(any(FlightSearch.class))).thenThrow(thrown);
                result = mockMvc.perform(get("/api/itineraries")
                        .param("origin", "MAD").param("destination", "BCN").param("date", "2026-06-01"))
                        .andReturn();
                expectedStatus = 500;
            }
            case 1 -> {
                thrown = new SearchInterruptedException(message, cause);
                when(searchFlights.search(any(FlightSearch.class))).thenThrow(thrown);
                result = mockMvc.perform(get("/api/itineraries")
                        .param("origin", "mad").param("destination", "bcn").param("date", "2026-06-01"))
                        .andReturn();
                expectedStatus = 503;
            }
            default -> {
                var request = get("/api/itineraries");
                // Always at least one invalid parameter: a bad date, optionally with other problems.
                request.param("date", random.nextBoolean() ? "2026-02-30" : token(random, 1 + random.nextInt(8)));
                if (random.nextBoolean()) {
                    request.param("origin", token(random, 1 + random.nextInt(6)));
                }
                if (random.nextBoolean()) {
                    request.param("destination", "BCN");
                }
                result = mockMvc.perform(request).andReturn();
                expectedStatus = 400;
            }
        }

        String body = result.getResponse().getContentAsString();
        String context = "scenario " + scenario + ", seed " + seed + ", body " + body;
        assertThat(result.getResponse().getStatus()).as("status, " + context).isEqualTo(expectedStatus);
        assertThat(body).as("body not empty, " + context).isNotBlank();
        assertThat(body).as("no cause message, " + context).doesNotContain(causeMessage);
        assertThat(body).as("no InvalidSearchRequestException name, " + context)
                .doesNotContain("InvalidSearchRequestException");
        STACK_MARKERS.forEach(marker -> assertThat(body).as("marker '" + marker + "', " + context)
                .doesNotContain(marker));
        if (thrown != null) {
            assertThat(body).as("no message, " + context).doesNotContain(message);
            assertThat(body).as("no class name, " + context).doesNotContain(thrown.getClass().getName());
            assertThat(body).as("no simple class name, " + context).doesNotContain(thrown.getClass().getSimpleName());
        }
    }

    private static RuntimeException randomUnexpected(Random random, String message, RuntimeException cause) {
        List<BiFunction<String, RuntimeException, RuntimeException>> factories = List.of(
                IllegalStateException::new,
                IllegalArgumentException::new,
                UnsupportedOperationException::new,
                (m, c) -> new ProviderCommunicationException(ProviderId.ALPHA, OptionalInt.empty(), m, c),
                (m, c) -> new NullPointerException(m),
                (m, c) -> new CustomFailure(m, c));
        return factories.get(random.nextInt(factories.size())).apply(message, cause);
    }

    private static String token(Random random, int length) {
        return random.ints(length, 0, ALPHABET.length())
                .collect(StringBuilder::new, (sb, i) -> sb.append(ALPHABET.charAt(i)), StringBuilder::append)
                .toString();
    }

    private static final class CustomFailure extends RuntimeException {
        CustomFailure(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
