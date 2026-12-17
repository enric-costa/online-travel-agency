package com.ota.domain;

/**
 * Use case: receives a {@link FlightSearch}, an {@link OfferFilter} and a {@link PageRequest} and asks the
 * {@link PagedFlightProviderPort} for that page of the matching offers. Where the filter and the paging are
 * applied, how many providers stand behind the port, and whether it caches, is not its concern. A provider
 * failure propagates to the caller.
 */
public final class SearchFlightsUseCase {

    private final PagedFlightProviderPort flightProvider;

    public SearchFlightsUseCase(PagedFlightProviderPort flightProvider) {
        this.flightProvider = flightProvider;
    }

    public OfferPage search(FlightSearch search, OfferFilter filter, PageRequest page) {
        return flightProvider.search(search, filter, page);
    }
}
