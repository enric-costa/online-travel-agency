package com.ota.domain;

import java.util.List;
import java.util.Optional;

/**
 * Adapts the live search to the paged port when results are not stored: the first page holds every offer of
 * the live result in the usual order and carries no cursors. Any anchor is rejected, as there is no stored set
 * to page through.
 */
public final class UnpagedFlightSearch implements PagedFlightSearcher {

    private final FlightSearcher live;

    public UnpagedFlightSearch(FlightSearcher live) {
        if (live == null) {
            throw new IllegalArgumentException("live must not be null");
        }
        this.live = live;
    }

    @Override
    public SearchPage firstPage(FlightSearch search, OfferFilter filter) {
        AggregatedResult result = live.search(search);
        List<PricedItinerary> sorted = result.itineraries().stream().filter(filter::matches).sorted(OfferOrder.BY_PRICE_THEN_ID).toList();
        return new SearchPage(sorted, result.outcomes(), Optional.empty(), Optional.empty());
    }

    @Override
    public SearchPage page(FlightSearch search, PageAnchor anchor) {
        throw new CursorNotSupportedException("Results are not stored, so there is no page to continue from");
    }
}
