package com.ota.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.Test;

class AggregationModelTest {

    private static ProviderOffer offer() {
        FlightSegment segment = new FlightSegment("IB", "Iberia", "IB123", "MAD", "LHR",
                Instant.parse("2030-01-01T10:00:00Z"), Instant.parse("2030-01-01T12:00:00Z"));
        return new ProviderOffer(ProviderId.ALPHA, "offer-1", List.of(segment),
                new Money(new BigDecimal("10.00"), "EUR"));
    }

    private static PricedItinerary itinerary() {
        return PricedItinerary.of(offer(), new Markup(new BigDecimal("5")), new Money(BigDecimal.ZERO, "EUR"));
    }

    private static ProviderOutcome outcome() {
        return new ProviderOutcome(ProviderId.ALPHA, ProviderOutcome.Status.SUCCESS, Duration.ofMillis(5));
    }

    // AggregatedResult

    @Test
    void aggregatedResultRejectsNullLists() {
        assertThatThrownBy(() -> new AggregatedResult(null, List.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("itineraries");
        assertThatThrownBy(() -> new AggregatedResult(List.of(), null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("outcomes");
    }

    @Test
    void aggregatedResultRejectsNullElements() {
        assertThatThrownBy(() -> new AggregatedResult(Arrays.asList(itinerary(), null), List.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("itineraries");
        assertThatThrownBy(() -> new AggregatedResult(List.of(), Arrays.asList(outcome(), null)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("outcomes");
    }

    @Test
    void aggregatedResultListsAreUnmodifiable() {
        AggregatedResult result = new AggregatedResult(List.of(itinerary()), List.of(outcome()));

        assertThatThrownBy(() -> result.itineraries().add(itinerary())).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.outcomes().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void aggregatedResultCopiesInputListsDefensively() {
        List<PricedItinerary> offers = new ArrayList<>(List.of(itinerary()));
        List<ProviderOutcome> outcomes = new ArrayList<>(List.of(outcome()));

        AggregatedResult result = new AggregatedResult(offers, outcomes);
        offers.clear();
        outcomes.add(outcome());

        assertThat(result.itineraries()).hasSize(1);
        assertThat(result.outcomes()).hasSize(1);
    }

    // ProviderOutcome

    @Test
    void outcomeRejectsNullFields() {
        Duration elapsed = Duration.ZERO;
        assertThatThrownBy(() -> new ProviderOutcome(null, ProviderOutcome.Status.SUCCESS, elapsed))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("provider");
        assertThatThrownBy(() -> new ProviderOutcome(ProviderId.ALPHA, null, elapsed))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("status");
        assertThatThrownBy(() -> new ProviderOutcome(ProviderId.ALPHA, ProviderOutcome.Status.FAILED, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("elapsed");
    }

    @Test
    void outcomeRejectsNegativeElapsedTime() {
        assertThatThrownBy(() -> new ProviderOutcome(ProviderId.ALPHA, ProviderOutcome.Status.TIMED_OUT,
                Duration.ofMillis(-1)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("elapsed");
    }

    @Test
    void outcomeAcceptsZeroElapsedTime() {
        assertThat(new ProviderOutcome(ProviderId.BETA, ProviderOutcome.Status.FAILED, Duration.ZERO).elapsed())
                .isEqualTo(Duration.ZERO);
    }

    // SearchInterruptedException

    @Test
    void searchInterruptedExceptionKeepsMessageAndCause() {
        InterruptedException cause = new InterruptedException("stop");

        SearchInterruptedException exception = new SearchInterruptedException("interrupted", cause);

        assertThat(exception).isInstanceOf(RuntimeException.class).hasMessage("interrupted").hasCause(cause);
    }
}
