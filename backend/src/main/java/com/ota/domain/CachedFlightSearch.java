package com.ota.domain;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Cache-aside decorator over the live search, paged by keyset. A ready stored set answers the first page
 * without calling the providers; otherwise the live search runs, its result is saved unless every provider
 * failed, and the first page is built from the sorted live result. A failing store never fails a first
 * search: it is logged and the live result answers. A page reached through an anchor is read from the
 * store only and never runs the live search.
 */
public final class CachedFlightSearch implements PagedFlightSearcher {

    private static final System.Logger LOG = System.getLogger(CachedFlightSearch.class.getName());

    private final FlightSearcher live;
    private final ResultStore store;
    private final ResultTtl ttl;
    private final int pageSize;
    private final Clock clock;

    public CachedFlightSearch(FlightSearcher live, ResultStore store, ResultTtl ttl, int pageSize, Clock clock) {
        if (live == null || store == null || ttl == null || clock == null) {
            throw new IllegalArgumentException("live, store, ttl and clock must not be null");
        }
        if (pageSize <= 0) {
            throw new IllegalArgumentException("pageSize must be positive but was " + pageSize);
        }
        this.live = live;
        this.store = store;
        this.ttl = ttl;
        this.pageSize = pageSize;
        this.clock = clock;
    }

    @Override
    public SearchPage firstPage(FlightSearch search, OfferFilter filter) {
        SearchKey key = SearchKey.of(search);
        Optional<SearchPage> stored = readFirstStoredPage(key, filter);
        if (stored.isPresent()) {
            return stored.get();
        }
        AggregatedResult result = live.search(search);
        if (result.isTotalFailure()) {
            return new SearchPage(List.of(), result.outcomes(), Optional.empty(), Optional.empty());
        }
        Optional<UUID> savedId = save(key, result);
        List<PricedItinerary> sorted = result.itineraries().stream().filter(filter::matches).sorted(OfferOrder.BY_PRICE_THEN_ID).toList();
        List<PricedItinerary> offers = sorted.stream().limit(pageSize).toList();
        boolean hasMore = sorted.size() > pageSize;
        Optional<PageAnchor> next = savedId.filter(id -> hasMore)
                .map(id -> anchor(id, key, filter, Direction.FORWARD, offers.getLast()));
        return new SearchPage(offers, result.outcomes(), next, Optional.empty());
    }

    @Override
    public SearchPage page(FlightSearch search, PageAnchor anchor) {
        ReadySetRef ref;
        StoredPage stored;
        try {
            Optional<ReadySetRef> found = store.findReadyById(anchor.resultSetId(), clock.instant());
            if (found.isEmpty()) {
                throw new ResultSetExpiredException("The result set " + anchor.resultSetId() + " is not available");
            }
            ref = found.get();
            stored = store.readPage(ref, anchor.filter(), anchor.direction(), Optional.of(anchor.position()), pageSize);
        } catch (ResultSetExpiredException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING,
                    "Reading a page of result set %s failed".formatted(anchor.resultSetId()), e);
            throw new PageUnavailableException("Reading a page of result set " + anchor.resultSetId() + " failed", e);
        }
        return toPage(ref, anchor.key(), anchor.filter(), anchor.direction(), Optional.of(anchor.position()), stored);
    }

    private Optional<SearchPage> readFirstStoredPage(SearchKey key, OfferFilter filter) {
        try {
            return store.findReady(key, clock.instant()).map(ref -> toPage(ref, key, filter, Direction.FORWARD,
                    Optional.empty(), store.readPage(ref, filter, Direction.FORWARD, Optional.empty(), pageSize)));
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING,
                    "Reading the result store failed for %s, running the live search".formatted(key), e);
            return Optional.empty();
        }
    }

    private static SearchPage toPage(ReadySetRef ref, SearchKey key, OfferFilter filter, Direction direction,
            Optional<SortPosition> from, StoredPage stored) {
        List<PricedItinerary> offers = stored.offers();
        if (offers.isEmpty()) {
            return new SearchPage(offers, ref.outcomes(), Optional.empty(), Optional.empty());
        }
        PricedItinerary first = offers.getFirst();
        PricedItinerary last = offers.getLast();
        Optional<PageAnchor> next;
        Optional<PageAnchor> previous;
        if (direction == Direction.FORWARD) {
            next = Optional.of(stored.hasMore()).filter(more -> more)
                    .map(more -> anchor(ref.id(), key, filter, Direction.FORWARD, last));
            previous = from.map(position -> anchor(ref.id(), key, filter, Direction.BACKWARD, first));
        } else {
            previous = Optional.of(stored.hasMore()).filter(more -> more)
                    .map(more -> anchor(ref.id(), key, filter, Direction.BACKWARD, first));
            next = Optional.of(anchor(ref.id(), key, filter, Direction.FORWARD, last));
        }
        return new SearchPage(offers, ref.outcomes(), next, previous);
    }

    private static PageAnchor anchor(UUID setId, SearchKey key, OfferFilter filter, Direction direction, PricedItinerary offer) {
        return new PageAnchor(setId, key, direction, SortPosition.of(offer), filter);
    }

    private Optional<UUID> save(SearchKey key, AggregatedResult result) {
        try {
            return Optional.of(store.save(ResultSet.of(key, result, clock.instant(), ttl)));
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING,
                    "Saving the result set failed for %s, answering from the live result".formatted(key), e);
            return Optional.empty();
        }
    }
}
