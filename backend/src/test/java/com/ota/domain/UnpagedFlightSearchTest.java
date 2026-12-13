package com.ota.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Examples for {@link UnpagedFlightSearch}. */
class UnpagedFlightSearchTest {

    private static final FlightSearch SEARCH = new FlightSearch("mad", "bcn", LocalDate.of(2030, 2, 1));

    @Test
    @DisplayName("the first page holds every live offer sorted by price then id, with no cursors")
    void firstPageHasAllOffersSortedWithoutCursors() {
        List<PricedItinerary> offers = List.of(
                itinerary("B", "20.00"), itinerary("C", "10.00"), itinerary("A", "20.00"), itinerary("D", "30.00"));
        AggregatedResult result = new AggregatedResult(offers, List.of(
                new ProviderOutcome(ProviderId.ALPHA, ProviderOutcome.Status.SUCCESS, Duration.ofMillis(5)),
                new ProviderOutcome(ProviderId.BETA, ProviderOutcome.Status.FAILED, Duration.ofMillis(7))));
        UnpagedFlightSearch search = new UnpagedFlightSearch(s -> result);

        SearchPage page = search.firstPage(SEARCH, OfferFilter.NONE);

        assertThat(page.offers()).extracting(PricedItinerary::itineraryId).containsExactly("C", "A", "B", "D");
        assertThat(page.outcomes()).isEqualTo(result.outcomes());
        assertThat(page.next()).isEmpty();
        assertThat(page.previous()).isEmpty();
    }

    @Test
    @DisplayName("a total failure is returned as an empty page with its outcomes")
    void totalFailureKeepsOutcomes() {
        AggregatedResult result = new AggregatedResult(List.of(), List.of(
                new ProviderOutcome(ProviderId.ALPHA, ProviderOutcome.Status.FAILED, Duration.ofMillis(5))));

        SearchPage page = new UnpagedFlightSearch(s -> result).firstPage(SEARCH, OfferFilter.NONE);

        assertThat(page.offers()).isEmpty();
        assertThat(page.isTotalFailure()).isTrue();
    }

    @Test
    @DisplayName("any anchor is rejected with CursorNotSupportedException")
    void pageIsNotSupported() {
        UnpagedFlightSearch search = new UnpagedFlightSearch(s -> new AggregatedResult(List.of(), List.of()));
        PageAnchor anchor = new PageAnchor(UUID.randomUUID(), SearchKey.of(SEARCH), Direction.FORWARD,
                new SortPosition(new BigDecimal("10.00"), "A"), OfferFilter.NONE);

        assertThatThrownBy(() -> search.page(SEARCH, anchor)).isInstanceOf(CursorNotSupportedException.class);
    }

    @Test
    @DisplayName("a null live searcher is rejected")
    void nullLiveIsRejected() {
        assertThatThrownBy(() -> new UnpagedFlightSearch(null)).isInstanceOf(IllegalArgumentException.class);
    }

    private static PricedItinerary itinerary(String id, String finalAmount) {
        FlightSegment segment = new FlightSegment("IB", "Iberia", "IB100", "MAD", "BCN",
                Instant.parse("2030-02-01T08:00:00Z"), Instant.parse("2030-02-01T10:00:00Z"));
        Money base = new Money(BigDecimal.valueOf(100, 2), "EUR");
        ProviderOffer offer = new ProviderOffer(ProviderId.ALPHA, "o-" + id, List.of(segment), base);
        return new PricedItinerary(id, offer, base, BigDecimal.ZERO, new Money(new BigDecimal(finalAmount), "EUR"));
    }
}
