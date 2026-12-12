package com.ota.infrastructure.web;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.ProblemDetail;

import com.ota.domain.FlightSearch;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOutcome;

class UnavailableResponsePropertyTest {

    private static final int CASES = 150;

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 1.3, 1.4, 1.5, 1.6</b>
     */
    @DisplayName("Feature: 010_provider_resilience_gaps, Property 2: The Unavailable_Response is fixed in shape "
            + "and mirrors the outcomes")
    @ParameterizedTest(name = "Feature: 010_provider_resilience_gaps, Property 2: The Unavailable_Response is "
            + "fixed in shape and mirrors the outcomes [seed={0}]")
    @MethodSource("seeds")
    void unavailableResponseIsFixedInShapeAndMirrorsOutcomes(long seed) {
        Random random = new Random(seed);
        ProviderId[] providers = ProviderId.values();
        List<ProviderOutcome.Status> nonSuccess = List.of(ProviderOutcome.Status.FAILED,
                ProviderOutcome.Status.TIMED_OUT);

        int outcomeCount = 1 + random.nextInt(6);
        List<ProviderOutcome> outcomes = IntStream.range(0, outcomeCount)
                .mapToObj(i -> new ProviderOutcome(
                        providers[random.nextInt(providers.length)],
                        nonSuccess.get(random.nextInt(nonSuccess.size())),
                        Duration.ofMillis(random.nextInt(30_000))))
                .toList();
        FlightSearch search = new FlightSearch(airport(random), airport(random),
                LocalDate.of(2026, 1, 1).plusDays(random.nextInt(365)));

        ProblemDetail problem = new ItinerariesExceptionHandler()
                .allProvidersUnavailable(new AllProvidersUnavailableException(search, outcomes));

        Map<String, Object> properties = problem.getProperties();
        List<ProviderStatusDto> expected = outcomes.stream().map(ProviderStatusDto::from).toList();

        assertThat(problem.getStatus()).as("status for seed %d", seed).isEqualTo(503);
        assertThat(problem.getTitle()).isEqualTo("All providers unavailable");
        assertThat(problem.getDetail()).isEqualTo("No provider could be searched. Please try again.");
        assertThat(properties).as("members for seed %d", seed)
                .containsEntry("code", "ALL_PROVIDERS_UNAVAILABLE")
                .doesNotContainKey("offers")
                .containsOnlyKeys("code", "providers");
        assertThat(properties.get("providers")).as("providers for outcomes %s (seed %d)", outcomes, seed)
                .isEqualTo(expected);
    }

    private static String airport(Random random) {
        return random.ints(3, 'A', 'Z' + 1)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
                .toString();
    }
}
