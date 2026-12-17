package com.ota.domain;

/**
 * Port to a source of flight offers that answers a search one page at a time, already narrowed by an
 * {@link OfferFilter}. It sits above {@link FlightProviderPort}: the offers of a search do not depend on the
 * filter or the page, so the implementation is free to keep the full set and apply both where it is cheapest.
 */
public interface PagedFlightProviderPort {

    /**
     * @return the page of offers of the search that match the filter, in price then itinerary id order
     * @throws ProviderCommunicationException if no offers are stored yet and a provider cannot be reached
     */
    OfferPage search(FlightSearch search, OfferFilter filter, PageRequest page);
}
