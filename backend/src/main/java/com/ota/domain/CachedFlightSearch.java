package com.ota.domain;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Cache-aside decorator over the live search. A ready stored set answers without calling the providers;
 * otherwise the live search runs, its result is saved unless every provider failed, and the first offers
 * are returned. A failing store never fails the search: it is logged and the live result answers.
 */
public final class CachedFlightSearch implements FlightSearcher {

    private static final System.Logger LOG = System.getLogger(CachedFlightSearch.class.getName());

    private final FlightSearcher live;
    private final ResultStore store;
    private final ResultTtl ttl;
    private final int responseBound;
    private final Clock clock;

    public CachedFlightSearch(FlightSearcher live, ResultStore store, ResultTtl ttl, int responseBound, Clock clock) {
        if (live == null || store == null || ttl == null || clock == null) {
            throw new IllegalArgumentException("live, store, ttl and clock must not be null");
        }
        if (responseBound <= 0) {
            throw new IllegalArgumentException("responseBound must be positive but was " + responseBound);
        }
        this.live = live;
        this.store = store;
        this.ttl = ttl;
        this.responseBound = responseBound;
        this.clock = clock;
    }

    @Override
    public AggregatedResult search(FlightSearch search) {
        SearchKey key = SearchKey.of(search);
        Optional<AggregatedResult> stored = readStored(key);
        if (stored.isPresent()) {
            return stored.get();
        }
        AggregatedResult result = live.search(search);
        if (result.isTotalFailure()) {
            return result;
        }
        save(key, result);
        return new AggregatedResult(OfferOrder.firstOf(result.itineraries(), responseBound), result.outcomes());
    }

    private Optional<AggregatedResult> readStored(SearchKey key) {
        try {
            return store.findReady(key, clock.instant()).map(ref -> {
                List<PricedItinerary> offers = store.firstPage(ref, responseBound);
                return new AggregatedResult(offers, ref.outcomes());
            });
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING,
                    "Reading the result store failed for %s, running the live search".formatted(key), e);
            return Optional.empty();
        }
    }

    private void save(SearchKey key, AggregatedResult result) {
        try {
            Instant createdAt = clock.instant();
            store.save(ResultSet.of(key, result, createdAt, ttl));
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING,
                    "Saving the result set failed for %s, answering from the live result".formatted(key), e);
        }
    }
}
