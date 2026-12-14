package com.ota.domain;

import java.time.Clock;
import java.time.Duration;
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
    private final Duration staleWindow;
    private final Duration flightWait;
    private final SingleFlight<SearchKey, FlightOutcome> flights = new SingleFlight<>();

    private static final Duration DEFAULT_FLIGHT_WAIT = Duration.ofSeconds(15);

    public CachedFlightSearch(FlightSearcher live, ResultStore store, ResultTtl ttl, int pageSize, Clock clock) {
        this(live, store, ttl, pageSize, clock, Duration.ZERO, DEFAULT_FLIGHT_WAIT);
    }

    public CachedFlightSearch(FlightSearcher live, ResultStore store, ResultTtl ttl, int pageSize, Clock clock,
            Duration staleWindow, Duration flightWait) {
        if (live == null || store == null || ttl == null || clock == null) {
            throw new IllegalArgumentException("live, store, ttl and clock must not be null");
        }
        if (pageSize <= 0) {
            throw new IllegalArgumentException("pageSize must be positive but was " + pageSize);
        }
        if (staleWindow == null || staleWindow.isNegative()) {
            throw new IllegalArgumentException("staleWindow must be zero or positive but was " + staleWindow);
        }
        if (flightWait == null || flightWait.isNegative() || flightWait.isZero()) {
            throw new IllegalArgumentException("flightWait must be positive but was " + flightWait);
        }
        this.staleWindow = staleWindow;
        this.flightWait = flightWait;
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
            logSource(key, "store");
            return stored.get();
        }
        FlightOutcome outcome = flights.run(key, flightWait, () -> miss(key, search));
        return switch (outcome) {
            case FlightOutcome.Stored hit -> {
                SearchPage page = storedFirstPage(hit.ref(), key, filter);
                logSource(key, "store");
                yield page;
            }
            case FlightOutcome.Live liveOutcome -> {
                SearchPage page = liveFirstPage(liveOutcome, key, filter);
                logSource(key, "live");
                yield page;
            }
        };
    }

    /** One INFO line per answered first page, read by {@code perf/report.py} for the cache hit rate. */
    private static void logSource(SearchKey key, String source) {
        LOG.log(System.Logger.Level.INFO, "Search answered source=%s key=%s".formatted(source, key));
    }

    private FlightOutcome miss(SearchKey key, FlightSearch search) {
        try {
            Optional<ReadySetRef> ready = store.findReady(key, clock.instant());
            if (ready.isPresent()) {
                return new FlightOutcome.Stored(ready.get());
            }
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING,
                    "Re-checking the result store failed for %s, running the live search".formatted(key), e);
        }
        AggregatedResult result = live.search(search);
        if (result.isTotalFailure()) {
            return new FlightOutcome.Live(result, Optional.empty());
        }
        return new FlightOutcome.Live(result, save(key, result));
    }

    private SearchPage storedFirstPage(ReadySetRef ref, SearchKey key, OfferFilter filter) {
        try {
            StoredPage stored = store.readPage(ref, filter, Direction.FORWARD, Optional.empty(), pageSize);
            return withTotal(toPage(ref, key, filter, Direction.FORWARD, Optional.empty(), stored), ref, filter);
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Reading result set %s failed".formatted(ref.id()), e);
            throw new PageUnavailableException("Reading result set " + ref.id() + " failed", e);
        }
    }

    private SearchPage liveFirstPage(FlightOutcome.Live outcome, SearchKey key, OfferFilter filter) {
        AggregatedResult result = outcome.result();
        if (result.isTotalFailure()) {
            return staleOrFailure(key, filter, result);
        }
        List<PricedItinerary> sorted = result.itineraries().stream().filter(filter::matches).sorted(OfferOrder.BY_PRICE_THEN_ID).toList();
        List<PricedItinerary> offers = sorted.stream().limit(pageSize).toList();
        boolean hasMore = sorted.size() > pageSize;
        Optional<PageAnchor> next = outcome.savedId().filter(id -> hasMore)
                .map(id -> anchor(id, key, filter, Direction.FORWARD, offers.getLast()));
        return new SearchPage(offers, result.outcomes(), next, Optional.empty()).withTotal(sorted.size());
    }

    /**
     * On a total failure, serves the first filtered page of the newest stale set within the window, flagged
     * stale, with the stored provider statuses and no cursors (a cursor into a stale set would answer 410).
     * Without a stale set, with a zero window or when a store call fails, the total failure is returned.
     */
    private SearchPage staleOrFailure(SearchKey key, OfferFilter filter, AggregatedResult result) {
        SearchPage failure = new SearchPage(List.of(), result.outcomes(), Optional.empty(), Optional.empty());
        if (staleWindow.isZero()) {
            return failure;
        }
        try {
            return store.findStale(key, clock.instant(), staleWindow)
                    .map(ref -> {
                        StoredPage stored = store.readPage(ref, filter, Direction.FORWARD, Optional.empty(), pageSize);
                        return withTotal(new SearchPage(stored.offers(), ref.outcomes(), Optional.empty(),
                                Optional.empty(), true), ref, filter);
                    })
                    .orElse(failure);
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING,
                    "Reading a stale result set failed for %s, answering the total failure".formatted(key), e);
            return failure;
        }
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
            return store.findReady(key, clock.instant()).map(ref -> withTotal(toPage(ref, key, filter,
                    Direction.FORWARD, Optional.empty(),
                    store.readPage(ref, filter, Direction.FORWARD, Optional.empty(), pageSize)), ref, filter));
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING,
                    "Reading the result store failed for %s, running the live search".formatted(key), e);
            return Optional.empty();
        }
    }

    /**
     * Adds the number of matching offers to a first page. A failing count only leaves the total out: the
     * page itself was read and is still good.
     */
    private SearchPage withTotal(SearchPage page, ReadySetRef ref, OfferFilter filter) {
        try {
            return page.withTotal(store.countMatching(ref, filter));
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING,
                    "Counting the offers of result set %s failed, answering without a total".formatted(ref.id()), e);
            return page;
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
