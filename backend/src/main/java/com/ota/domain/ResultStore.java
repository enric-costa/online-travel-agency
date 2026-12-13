package com.ota.domain;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Port of the store of search results. It finds a ready set by key, reads its first offers in
 * {@link OfferOrder#BY_PRICE_THEN_ID} order, and saves a new set. Implementations may fail with a runtime
 * exception; the caller decides how to degrade.
 */
public interface ResultStore {

    /** The newest ready set for the key that has not expired at {@code now}. */
    Optional<ReadySetRef> findReady(SearchKey key, Instant now);

    /** The first {@code limit} offers of the set, by final price then itinerary id. */
    List<PricedItinerary> firstPage(ReadySetRef set, int limit);

    /** Stores the set. It becomes readable only when every offer is saved. */
    void save(ResultSet set);
}
