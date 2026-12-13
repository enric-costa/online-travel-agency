package com.ota.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.ota.domain.SearchFlights;
import java.time.LocalDate;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ItinerariesInvalidRequestPropertyTest {

    private static final int CASES = 150;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 5.1, 5.2, 5.3, 5.5, 5.6, 5.7, 5.8</b>
     */
    @DisplayName("Feature: 004_basic_search_api, Property 4: Invalid requests are rejected completely and never reach the use case")
    @ParameterizedTest(name = "Feature: 004_basic_search_api, Property 4: Invalid requests are rejected completely and never reach the use case [seed={0}]")
    @MethodSource("seeds")
    void invalidRequestsAreRejectedAndNeverReachTheUseCase(long seed) throws Exception {
        Random random = new Random(seed);
        Request request = randomInvalidRequest(random);
        SearchFlights searchFlights = mock(SearchFlights.class);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new ItinerariesController(new com.ota.domain.UnpagedFlightSearch(searchFlights), new CursorCodec("test-secret")))
                .setControllerAdvice(new ItinerariesExceptionHandler())
                .build();

        MockHttpServletResponse response = mvc.perform(request.toGet()).andReturn().getResponse();
        String context = "seed " + seed + ", request " + request;

        assertThat(response.getStatus()).as("status, %s", context).isEqualTo(400);
        JsonNode errors = JSON.readTree(response.getContentAsString()).path("errors");
        assertThat(errors.isArray()).as("errors is an array, %s", context).isTrue();
        Set<String> reported = new TreeSet<>();
        errors.forEach(error -> {
            reported.add(error.path("parameter").asString());
            assertThat(error.path("code").asString()).as("code, %s", context).isNotBlank();
            assertThat(error.path("message").asString()).as("message, %s", context).isNotBlank();
        });
        assertThat(reported).as("invalid parameters, %s", context).isEqualTo(request.expectedInvalid());
        assertThat(errors.size()).as("one error per invalid parameter, %s", context).isEqualTo(reported.size());
        verifyNoInteractions(searchFlights);
    }

    private static Request randomInvalidRequest(Random random) {
        while (true) {
            boolean sameCodes = random.nextInt(4) == 0;
            String origin = random.nextBoolean() || sameCodes ? validAirport(random) : randomAirport(random);
            String destination = sameCodes ? randomCase(random, origin) : randomAirport(random);
            String date = random.nextInt(3) == 0 ? randomDate(random) : validDate(random);
            Request request = new Request(origin, destination, date);
            if (!request.expectedInvalid().isEmpty()) {
                return request;
            }
        }
    }

    /** Valid, invalid or absent, with the absent and invalid shapes covering every rule. */
    private static String randomAirport(Random random) {
        return switch (random.nextInt(8)) {
            case 0 -> null;
            case 1 -> random.nextBoolean() ? "" : "   ";
            case 2 -> letters(random, 2);
            case 3 -> letters(random, 4 + random.nextInt(3));
            case 4 -> "M" + random.nextInt(10) + "D";
            case 5 -> " " + letters(random, 2);
            default -> validAirport(random);
        };
    }

    private static String randomDate(Random random) {
        return switch (random.nextInt(8)) {
            case 0 -> null;
            case 1 -> random.nextBoolean() ? "" : "  ";
            case 2 -> "2026-02-30";
            case 3 -> "2026-13-01";
            case 4 -> "2026-6-1";
            case 5 -> "+12345-01-01";
            case 6 -> "2026" + (random.nextBoolean() ? "/" : "") + "06" + "01";
            default -> "not-a-date-" + random.nextInt(100);
        };
    }

    private static String validAirport(Random random) {
        return randomCase(random, letters(random, 3));
    }

    private static String validDate(Random random) {
        return LocalDate.of(2026, 1, 1).plusDays(random.nextInt(730)).toString();
    }

    private static String letters(Random random, int length) {
        return IntStream.range(0, length)
                .mapToObj(i -> String.valueOf((char) ('A' + random.nextInt(26))))
                .reduce("", String::concat);
    }

    private static String randomCase(Random random, String value) {
        return value.chars()
                .mapToObj(c -> String.valueOf((char) (random.nextBoolean() ? Character.toLowerCase(c) : Character.toUpperCase(c))))
                .reduce("", String::concat);
    }

    /** Request values as sent; a null value means the parameter is absent from the query. */
    private record Request(String origin, String destination, String date) {

        MockHttpServletRequestBuilder toGet() {
            MockHttpServletRequestBuilder builder = get("/api/itineraries");
            if (origin != null) {
                builder.param("origin", origin);
            }
            if (destination != null) {
                builder.param("destination", destination);
            }
            if (date != null) {
                builder.param("date", date);
            }
            return builder;
        }

        /** Independent oracle for the rules of Requirements 5.1 to 5.8. */
        Set<String> expectedInvalid() {
            Set<String> invalid = new TreeSet<>();
            boolean originOk = isAirport(origin);
            boolean destinationOk = isAirport(destination);
            if (!originOk) {
                invalid.add("origin");
            }
            if (!destinationOk) {
                invalid.add("destination");
            }
            if (!isDate(date)) {
                invalid.add("date");
            }
            if (originOk && destinationOk && origin.equalsIgnoreCase(destination)) {
                invalid.add("destination");
            }
            return invalid;
        }

        private static boolean isAirport(String value) {
            return value != null && value.length() == 3
                    && value.chars().allMatch(c -> (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z'));
        }

        private static boolean isDate(String value) {
            if (value == null || !value.matches("\\d{4}-\\d{2}-\\d{2}")) {
                return false;
            }
            try {
                LocalDate.parse(value);
                return true;
            } catch (java.time.format.DateTimeParseException e) {
                return false;
            }
        }
    }
}
