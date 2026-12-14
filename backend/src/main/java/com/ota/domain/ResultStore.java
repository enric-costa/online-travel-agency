package com.ota.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Port of the store of search results. It finds a ready set by key or by id, reads a page of its offers
 * in {@link OfferOrder#BY_PRICE_THEN_ID} order, and saves a new set. Implementations may fail with a
 * runtime exception; the caller decides how to degrade.
 */
public interface ResultStore {

    /** The newest ready set for the key that has not expired at {@code now}. */
    Optional<ReadySetRef> findReady(SearchKey key, Instant now);

    /** The newest ready set of the key that expired at or before {@code now} and after {@code now - window}. */
    Optional<ReadySetRef> findStale(SearchKey key, Instant now, Duration window);

    /** The set with this id if it is ready and has not expired at {@code now}. */
    Optional<ReadySetRef> findReadyById(UUID id, Instant now);

    /**
     * Reads at most {@code limit} offers of the set, always returned in ascending order. {@code FORWARD}
     * without a position reads from the start; with a position it reads the offers strictly after it.
     * {@code BACKWARD} requires a position and reads the offers strictly before it. {@code hasMore} tells
     * whether at least one more offer exists in the direction read. The {@code limit} is positive.
     */
    StoredPage readPage(ReadySetRef set, OfferFilter filter, Direction direction, Optional<SortPosition> from, int limit);

    /**
     * The number of offers of the set that match the filter. Without a filter it is the set's offer count.
     * The default reads every page and is correct for any store; adapters override it with a query.
     */
    default long countMatching(ReadySetRef set, OfferFilter filter) {
        if (filter.isEmpty()) {
            return set.offerCount();
        }
        long count = 0;
        Optional<SortPosition> from = Optional.empty();
        StoredPage page;
        do {
            page = readPage(set, filter, Direction.FORWARD, from, 1000);
            count += page.offers().size();
            from = page.offers().isEmpty() ? from : Optional.of(SortPosition.of(page.offers().getLast()));
        } while (page.hasMore());
        return count;
    }

    /** Stores the set and returns its id. It becomes readable only when every offer is saved. */
    UUID save(ResultSet set);

    /**
     * Starts the streaming write of a set for the key, as a building set that expires from {@code now}
     * and is not readable until {@link ResultSetWriter#complete} succeeds.
     */
    ResultSetWriter begin(SearchKey key, Instant now);
}
