package com.ota.domain;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * Cache-aside decorator over the live search, paged by keyset. A ready stored set answers the first page
 * without calling the providers; otherwise the providers stream into a new stored set, which is completed
 * unless every provider failed, and the first page is read from the store. If the set cannot be started,
 * the in-memory live search answers and its result is saved best effort. A failure after the set started
 * answers {@link PageUnavailableException}. A page reached through an anchor is read from the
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
    /** Figures of the misses whose first Page has not been read yet, by result set id. */
    private final Map<UUID, MissTrace> misses = new ConcurrentHashMap<>();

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
                MissTrace trace = misses.remove(hit.ref().id());
                long begin = System.nanoTime();
                SearchPage page = storedFirstPage(hit.ref(), key, filter);
                if (trace != null) {
                    logMiss(trace, millisSince(begin));
                }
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

    private static void logSource(SearchKey key, String source) {
        LOG.log(System.Logger.Level.INFO, "Search answered source=%s key=%s".formatted(source, key));
    }

    private static long millisSince(long beginNanos) {
        return Duration.ofNanos(Math.max(System.nanoTime() - beginNanos, 0)).toMillis();
    }

    /**
     * One INFO line per streamed miss, in a stable key=value format read by {@code perf/report.py}:
     * {@code Search miss key=<date>:<origin>-<destination> received_alpha=N received_beta=N received_gamma=N
     * stored=N fetch_staging_ms=N dedup_ready_ms=N first_page_ms=N}. {@code received_*} counts the validated
     * offers each Provider handed to the writer, {@code stored} the offers of the ready set.
     */
    private static void logMiss(MissTrace trace, long firstPageMs) {
        String received = Arrays.stream(ProviderId.values())
                .map(id -> "received_%s=%d".formatted(id.name().toLowerCase(Locale.ROOT), trace.received().getOrDefault(id, 0L)))
                .collect(Collectors.joining(" "));
        SearchKey key = trace.key();
        LOG.log(System.Logger.Level.INFO, "Search miss key=%s:%s-%s %s stored=%d fetch_staging_ms=%d dedup_ready_ms=%d first_page_ms=%d"
                .formatted(key.date(), key.origin(), key.destination(), received, trace.stored(),
                        trace.fetchStagingMs(), trace.dedupReadyMs(), firstPageMs));
    }

    /** Figures of a streamed miss, kept until its first Page has been read. */
    private record MissTrace(SearchKey key, Map<ProviderId, Long> received, int stored, long fetchStagingMs,
            long dedupReadyMs) { }

    /** Counts the offers each Provider hands to the writer, without changing what is written. */
    private static final class CountingWriter implements ResultSetWriter {

        private final ResultSetWriter delegate;
        private final Map<ProviderId, AtomicLong> counts = new ConcurrentHashMap<>();

        CountingWriter(ResultSetWriter delegate) {
            this.delegate = delegate;
        }

        @Override
        public StoredOfferIntake open(ProviderId provider) {
            StoredOfferIntake intake = delegate.open(provider);
            AtomicLong count = counts.computeIfAbsent(provider, id -> new AtomicLong());
            return new StoredOfferIntake() {
                @Override
                public void accept(PricedItinerary offer) {
                    intake.accept(offer);
                    count.incrementAndGet();
                }

                @Override
                public void commit() {
                    intake.commit();
                }

                @Override
                public void discard() {
                    intake.discard();
                }
            };
        }

        @Override
        public ReadySetRef complete(List<ProviderOutcome> outcomes, Instant createdAt, Instant expiresAt) {
            return delegate.complete(outcomes, createdAt, expiresAt);
        }

        @Override
        public void abort() {
            delegate.abort();
        }

        Map<ProviderId, Long> received() {
            Map<ProviderId, Long> received = new EnumMap<>(ProviderId.class);
            counts.forEach((id, count) -> received.put(id, count.get()));
            return received;
        }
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
        ResultSetWriter writer;
        try {
            writer = store.begin(key, clock.instant());
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING,
                    "Starting a result set failed for %s, running the in-memory live search".formatted(key), e);
            return liveInMemory(key, search);
        }
        return streamInto(writer, key, search);
    }

    private FlightOutcome liveInMemory(SearchKey key, FlightSearch search) {
        AggregatedResult result = live.search(search);
        if (result.isTotalFailure()) {
            return new FlightOutcome.Live(result, Optional.empty());
        }
        return new FlightOutcome.Live(result, save(key, result));
    }

    /**
     * Streams the providers into the begun set. A total failure removes the set and answers the failure for
     * the stale path; otherwise the set becomes ready and the first page is read from it. Any other failure
     * removes the set and answers {@link PageUnavailableException}.
     */
    private FlightOutcome streamInto(ResultSetWriter writer, SearchKey key, FlightSearch search) {
        try {
            CountingWriter counting = new CountingWriter(writer);
            long fetchBegin = System.nanoTime();
            List<ProviderOutcome> outcomes = live.searchInto(search, counting);
            long fetchStagingMs = millisSince(fetchBegin);
            AggregatedResult summary = new AggregatedResult(List.of(), outcomes);
            if (summary.isTotalFailure()) {
                abortQuietly(writer, key);
                return new FlightOutcome.Live(summary, Optional.empty());
            }
            Instant createdAt = clock.instant();
            Instant expiresAt = ttl.expiresAt(createdAt, isPartial(outcomes));
            long readyBegin = System.nanoTime();
            ReadySetRef ref = writer.complete(outcomes, createdAt, expiresAt);
            misses.put(ref.id(), new MissTrace(key, counting.received(), ref.offerCount(), fetchStagingMs,
                    millisSince(readyBegin)));
            return new FlightOutcome.Stored(ref);
        } catch (SearchInterruptedException e) {
            abortQuietly(writer, key);
            throw e;
        } catch (RuntimeException e) {
            abortQuietly(writer, key);
            LOG.log(System.Logger.Level.WARNING, "Streaming the result set failed for %s".formatted(key), e);
            throw new PageUnavailableException("Storing the search result failed for " + key, e);
        }
    }

    private static boolean isPartial(List<ProviderOutcome> outcomes) {
        return outcomes.stream().anyMatch(o -> o.status() == ProviderOutcome.Status.SUCCESS)
                && outcomes.stream().anyMatch(o -> o.status() != ProviderOutcome.Status.SUCCESS);
    }

    private static void abortQuietly(ResultSetWriter writer, SearchKey key) {
        try {
            writer.abort();
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Aborting the building result set failed for %s".formatted(key), e);
        }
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
