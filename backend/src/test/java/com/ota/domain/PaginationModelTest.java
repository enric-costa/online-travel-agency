package com.ota.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PaginationModelTest {

    private static final SearchKey KEY = new SearchKey(LocalDate.parse("2027-03-01"), "lis", "ams");
    private static final SortPosition POSITION = new SortPosition(new BigDecimal("10.00"), "id-1");

    private static ProviderOutcome outcome(ProviderOutcome.Status status) {
        return new ProviderOutcome(ProviderId.ALPHA, status, java.time.Duration.ZERO);
    }

    @Test
    void sortPositionOfTakesFinalPriceAndItineraryId() {
        FlightSegment segment = new FlightSegment("IB", "Iberia", "IB3201", "LIS", "MAD",
                Instant.parse("2026-01-01T07:00:00Z"), Instant.parse("2026-01-01T09:00:00Z"));
        Money price = new Money(new BigDecimal("100.00"), "EUR");
        PricedItinerary priced = PricedItinerary.of(
                new ProviderOffer(ProviderId.ALPHA, "A-1", List.of(segment), price),
                new Markup(new BigDecimal("5")),
                new Money(BigDecimal.ZERO, "EUR"));

        SortPosition position = SortPosition.of(priced);

        assertThat(position.price()).isEqualByComparingTo("105.00");
        assertThat(position.itineraryId()).isEqualTo(priced.itineraryId());
    }

    @Test
    void sortPositionRejectsBadArguments() {
        assertThatThrownBy(() -> new SortPosition(null, "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SortPosition(new BigDecimal("-1"), "x"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SortPosition(BigDecimal.ONE, " ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SortPosition.of(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void pageAnchorRejectsNulls() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> new PageAnchor(null, KEY, Direction.FORWARD, POSITION, OfferFilter.NONE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PageAnchor(id, null, Direction.FORWARD, POSITION, OfferFilter.NONE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PageAnchor(id, KEY, null, POSITION, OfferFilter.NONE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PageAnchor(id, KEY, Direction.BACKWARD, null, OfferFilter.NONE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void storedPageRejectsNullOffers() {
        assertThatThrownBy(() -> new StoredPage(null, false)).isInstanceOf(IllegalArgumentException.class);
        assertThat(new StoredPage(List.of(), true).hasMore()).isTrue();
    }

    @Test
    void searchPageRejectsNulls() {
        assertThatThrownBy(() -> new SearchPage(null, List.of(), Optional.empty(), Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SearchPage(List.of(), null, Optional.empty(), Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SearchPage(List.of(), List.of(), null, Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SearchPage(List.of(), List.of(), Optional.empty(), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void searchPageTotalFailureFollowsAggregatedResultRule() {
        assertThat(page(outcome(ProviderOutcome.Status.FAILED), outcome(ProviderOutcome.Status.TIMED_OUT))
                .isTotalFailure()).isTrue();
        assertThat(page(outcome(ProviderOutcome.Status.FAILED), outcome(ProviderOutcome.Status.SUCCESS))
                .isTotalFailure()).isFalse();
    }

    private static SearchPage page(ProviderOutcome... outcomes) {
        return new SearchPage(List.of(), List.of(outcomes), Optional.empty(), Optional.empty());
    }
}
