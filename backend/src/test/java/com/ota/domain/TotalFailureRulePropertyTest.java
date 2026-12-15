package com.ota.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class TotalFailureRulePropertyTest {

    private static final int CASES = 150;

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 1.1, 2.1, 2.2, 2.3</b>
     */
    @DisplayName("Feature: 010_provider_resilience_gaps, Property 1: A search is a total failure exactly when no "
            + "provider succeeded")
    @ParameterizedTest(name = "Feature: 010_provider_resilience_gaps, Property 1: A search is a total failure "
            + "exactly when no provider succeeded [seed={0}]")
    @MethodSource("seeds")
    void totalFailureExactlyWhenNoProviderSucceeded(long seed) {
        Random random = new Random(seed);
        ProviderOutcome.Status[] statuses = ProviderOutcome.Status.values();
        ProviderId[] providers = ProviderId.values();

        int outcomeCount = 1 + random.nextInt(6);
        List<ProviderOutcome> outcomes = IntStream.range(0, outcomeCount)
                .mapToObj(i -> new ProviderOutcome(
                        providers[random.nextInt(providers.length)],
                        statuses[random.nextInt(statuses.length)],
                        Duration.ofMillis(random.nextInt(10_000))))
                .toList();

        // Itineraries may be empty or not; they must never influence the rule.
        CollidingOfferGenerator generator = new CollidingOfferGenerator(seed);
        Markup markup = new Markup(BigDecimal.valueOf(random.nextInt(10_001), 2));
        List<PricedItinerary> itineraries = generator.mixedOffers(0, 4).stream()
                .map(offer -> PricedItinerary.of(offer, markup, new Money(BigDecimal.ZERO, "EUR")))
                .toList();

        boolean anySuccess = outcomes.stream().anyMatch(o -> o.status() == ProviderOutcome.Status.SUCCESS);

        AggregatedResult result = new AggregatedResult(itineraries, outcomes);
        AggregatedResult withoutItineraries = new AggregatedResult(List.of(), outcomes);

        assertThat(result.isTotalFailure())
                .as("isTotalFailure for outcomes %s and %d itineraries (seed %d)", outcomes, itineraries.size(), seed)
                .isEqualTo(!anySuccess);
        assertThat(withoutItineraries.isTotalFailure())
                .as("itineraries do not change the result for seed %d", seed)
                .isEqualTo(result.isTotalFailure());
    }
}
