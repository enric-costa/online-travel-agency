package com.ota.domain;

/** Port of the paged flight search: the first page of a search, and any page reached through an anchor. */
public interface PagedFlightSearcher {

    /** The first page of the search, running the live search if no stored set answers it. */
    SearchPage firstPage(FlightSearch search, OfferFilter filter);

    /**
     * The page the anchor stands for. Never runs a live search.
     *
     * @throws ResultSetExpiredException if the anchored set is absent, expired or not ready
     * @throws CursorNotSupportedException if this searcher does not page
     */
    SearchPage page(FlightSearch search, PageAnchor anchor);
}
