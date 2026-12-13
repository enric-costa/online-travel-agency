package com.ota.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Examples of the single flight and stale behaviour of {@link CachedFlightSearch} over fakes.
 *
 * <p><b>Validates: Requirements 2.5, 2.7, 3.4, 4.6, 4.7, 6.2</b>
 */
class CachedFlightSearchFlightExamplesTest {

    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final Duration COMPLETE_TTL = Duration.ofMinutes(5);
    private static final Duration PARTIAL_TTL = Duration.ofSeconds(30);
    private static final ResultTtl TTL = new ResultTtl(COMPLETE_TTL, PARTIAL_TTL);
    private static final FlightSearch SEARCH = new FlightSearch("MAD", "BCN", LocalDate.of(2030, 2, 1));
    private static final int PAGE_SIZE = 2;
    private static final Duration WAIT = Duration.ofSeconds(20);

    private final FakeStore store = new FakeStore();
    private final FakeLive live = new FakeLive();

    private CachedFlightSearch search(Duration staleWindow) {
        return new CachedFlightSearch(live, store, TTL, PAGE_SIZE, CLOCK, staleWindow, WAIT);
    }

    @Test
    @DisplayName("the Leader re-check finds a set saved just before and calls no provider")
    void leaderRecheckFindsSetSavedJustBefore() {
        List<PricedItinerary> stored = offers(3);
        ReadySetRef ref = new ReadySetRef(UUID.randomUUID(), completeOutcomes(), stored.size(), NOW.plus(COMPLETE_TTL));
        store.readyAnswers.add(Optional.empty());
        store.readyAnswers.add(Optional.of(ref));
        store.pageOffers = stored;

        SearchPage page = search(Duration.ZERO).firstPage(SEARCH, OfferFilter.NONE);

        assertThat(live.calls.get()).isZero();
        assertThat(store.findReadyCalls.get()).isEqualTo(2);
        assertThat(page.offers()).isEqualTo(stored.subList(0, PAGE_SIZE));
        assertThat(page.outcomes()).isEqualTo(ref.outcomes());
        assertThat(page.stale()).isFalse();
        assertThat(store.saved).isEmpty();
    }

    @Test
    @DisplayName("a failed save answers from the live result without a Cursor and releases the flight")
    void failedSaveAnswersLiveWithoutCursorAndReleasesFlight() {
        live.result = complete(offers(5));
        store.beginFailure = new IllegalStateException("db down");
        store.saveFailure = store.beginFailure;
        CachedFlightSearch cached = search(Duration.ZERO);

        SearchPage page = cached.firstPage(SEARCH, OfferFilter.NONE);

        assertThat(page.offers()).isEqualTo(OfferOrder.firstOf(live.result.itineraries(), PAGE_SIZE));
        assertThat(page.next()).as("5 offers, page size 2, but no saved set to point to").isEmpty();
        assertThat(page.previous()).isEmpty();
        assertThat(page.stale()).isFalse();

        cached.firstPage(SEARCH, OfferFilter.NONE);
        assertThat(live.calls.get()).as("the key was released, so a new flight ran").isEqualTo(2);
    }

    @Test
    @DisplayName("when the live search throws, the Leader and every Follower get the same exception")
    void liveFailureIsSharedByLeaderAndFollowers() throws Exception {
        int callers = 4;
        IllegalStateException failure = new IllegalStateException("boom");
        live.failure = failure;
        // Hold the live search until every caller has done its first store read, so the others join the flight.
        live.beforeSearch = () -> {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (store.findReadyCalls.get() < callers + 1 && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            Thread.sleep(100);
        };
        CachedFlightSearch cached = search(Duration.ZERO);

        ExecutorService pool = Executors.newFixedThreadPool(callers);
        try {
            List<Future<SearchPage>> futures = IntStream.range(0, callers)
                    .mapToObj(i -> pool.submit(() -> cached.firstPage(SEARCH, OfferFilter.NONE))).toList();
            for (Future<SearchPage> future : futures) {
                assertThatThrownBy(() -> future.get(20, TimeUnit.SECONDS))
                        .hasRootCause(failure)
                        .hasCauseInstanceOf(PageUnavailableException.class);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(live.calls.get()).isEqualTo(1);
        assertThat(store.saved).isEmpty();
    }

    @Test
    @DisplayName("a failing findStale returns the Total_Failure")
    void failingFindStaleReturnsTotalFailure() {
        live.result = totalFailure();
        store.staleFailure = new IllegalStateException("db down");

        SearchPage page = search(Duration.ofMinutes(10)).firstPage(SEARCH, OfferFilter.NONE);

        assertThat(store.findStaleCalls.get()).isEqualTo(1);
        assertThat(page.stale()).isFalse();
        assertThat(page.offers()).isEmpty();
        assertThat(page.outcomes()).isEqualTo(live.result.outcomes());
        assertThat(page.next()).isEmpty();
        assertThat(page.previous()).isEmpty();
    }

    @Test
    @DisplayName("a window of zero never serves stale")
    void zeroWindowNeverServesStale() {
        live.result = totalFailure();
        store.staleRef = new ReadySetRef(UUID.randomUUID(), completeOutcomes(), 3, NOW.minusSeconds(1));
        store.pageOffers = offers(3);

        SearchPage page = search(Duration.ZERO).firstPage(SEARCH, OfferFilter.NONE);

        assertThat(store.findStaleCalls.get()).isZero();
        assertThat(page.stale()).isFalse();
        assertThat(page.offers()).isEmpty();
        assertThat(page.outcomes()).isEqualTo(live.result.outcomes());
    }

    @Test
    @DisplayName("a partial result is saved with the partial TTL and returned with stale false")
    void partialResultIsSavedWithPartialTtlAndNotStale() {
        live.result = new AggregatedResult(offers(3), List.of(
                outcome(ProviderId.ALPHA, ProviderOutcome.Status.SUCCESS),
                outcome(ProviderId.BETA, ProviderOutcome.Status.TIMED_OUT)));
        store.staleRef = new ReadySetRef(UUID.randomUUID(), completeOutcomes(), 1, NOW.minusSeconds(1));

        SearchPage page = search(Duration.ofMinutes(10)).firstPage(SEARCH, OfferFilter.NONE);

        assertThat(store.saved).hasSize(1);
        assertThat(store.saved.getFirst().expiresAt()).isEqualTo(NOW.plus(PARTIAL_TTL));
        assertThat(page.stale()).isFalse();
        assertThat(page.outcomes()).isEqualTo(live.result.outcomes());
        assertThat(page.offers()).isEqualTo(OfferOrder.firstOf(live.result.itineraries(), PAGE_SIZE));
        assertThat(store.findStaleCalls.get()).isZero();
    }

    @Test
    @DisplayName("a flight that ended is not reused, after a failure result or after an exception")
    void endedFlightIsNotReused() {
        CachedFlightSearch cached = search(Duration.ZERO);

        live.result = totalFailure();
        cached.firstPage(SEARCH, OfferFilter.NONE);
        cached.firstPage(SEARCH, OfferFilter.NONE);
        assertThat(live.calls.get()).isEqualTo(2);

        live.failure = new IllegalStateException("boom");
        assertThatThrownBy(() -> cached.firstPage(SEARCH, OfferFilter.NONE))
                .isInstanceOf(PageUnavailableException.class).hasCause(live.failure);

        live.failure = null;
        live.result = complete(offers(1));
        SearchPage page = cached.firstPage(SEARCH, OfferFilter.NONE);

        assertThat(live.calls.get()).isEqualTo(4);
        assertThat(page.offers()).hasSize(1);
        assertThat(store.saved).hasSize(1);
    }

    private static List<ProviderOutcome> completeOutcomes() {
        return List.of(outcome(ProviderId.ALPHA, ProviderOutcome.Status.SUCCESS),
                outcome(ProviderId.BETA, ProviderOutcome.Status.SUCCESS),
                outcome(ProviderId.GAMMA, ProviderOutcome.Status.SUCCESS));
    }

    private static AggregatedResult complete(List<PricedItinerary> offers) {
        return new AggregatedResult(offers, completeOutcomes());
    }

    private static AggregatedResult totalFailure() {
        return new AggregatedResult(List.of(), List.of(
                outcome(ProviderId.ALPHA, ProviderOutcome.Status.FAILED),
                outcome(ProviderId.BETA, ProviderOutcome.Status.TIMED_OUT),
                outcome(ProviderId.GAMMA, ProviderOutcome.Status.FAILED)));
    }

    private static ProviderOutcome outcome(ProviderId provider, ProviderOutcome.Status status) {
        return new ProviderOutcome(provider, status, Duration.ofMillis(120));
    }

    private static List<PricedItinerary> offers(int count) {
        return IntStream.range(0, count).mapToObj(i -> itinerary("it-" + i, 10 + i * 10)).toList();
    }

    private static PricedItinerary itinerary(String id, int price) {
        FlightSegment segment = new FlightSegment("IB", "Iberia", "IB100", "MAD", "BCN",
                Instant.parse("2030-02-01T08:00:00Z"), Instant.parse("2030-02-01T10:00:00Z"));
        Money base = new Money(BigDecimal.valueOf(100, 2), "EUR");
        ProviderOffer offer = new ProviderOffer(ProviderId.ALPHA, "o-" + id, List.of(segment), base);
        return new PricedItinerary(id, offer, base, BigDecimal.ZERO,
                new Money(BigDecimal.valueOf(price * 100L, 2), "EUR"));
    }

    @FunctionalInterface
    private interface Interruptible {
        void run() throws InterruptedException;
    }

    private static final class FakeLive implements FlightSearcher {
        final AtomicInteger calls = new AtomicInteger();
        volatile AggregatedResult result;
        volatile RuntimeException failure;
        volatile Interruptible beforeSearch = () -> { };

        @Override
        public AggregatedResult search(FlightSearch search) {
            calls.incrementAndGet();
            try {
                beforeSearch.run();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SearchInterruptedException("interrupted", e);
            }
            if (failure != null) {
                throw failure;
            }
            return result;
        }
    }

    /** A scripted store: no ready set unless queued, an optional stale set, and switchable failures. */
    private static final class FakeStore implements ResultStore {
        final AtomicInteger findReadyCalls = new AtomicInteger();
        final AtomicInteger findStaleCalls = new AtomicInteger();
        final List<ResultSet> saved = new CopyOnWriteArrayList<>();
        final List<Optional<ReadySetRef>> readyAnswers = new ArrayList<>();
        volatile ReadySetRef staleRef;
        volatile RuntimeException staleFailure;
        volatile RuntimeException saveFailure;
        volatile RuntimeException beginFailure;
        volatile List<PricedItinerary> pageOffers = List.of();

        @Override
        public synchronized Optional<ReadySetRef> findReady(SearchKey key, Instant now) {
            int call = findReadyCalls.getAndIncrement();
            return call < readyAnswers.size() ? readyAnswers.get(call) : Optional.empty();
        }

        @Override
        public Optional<ReadySetRef> findStale(SearchKey key, Instant now, Duration window) {
            findStaleCalls.incrementAndGet();
            if (staleFailure != null) {
                throw staleFailure;
            }
            return Optional.ofNullable(staleRef);
        }

        @Override
        public Optional<ReadySetRef> findReadyById(UUID id, Instant now) {
            return Optional.empty();
        }

        @Override
        public StoredPage readPage(ReadySetRef set, OfferFilter filter, Direction direction,
                Optional<SortPosition> from, int limit) {
            List<PricedItinerary> all = saved.isEmpty() ? pageOffers
                    : OfferOrder.firstOf(saved.getLast().offers(), Integer.MAX_VALUE);
            return new StoredPage(all.stream().limit(limit).toList(), all.size() > limit);
        }

        @Override
        public ResultSetWriter begin(SearchKey key, java.time.Instant now) {
            if (beginFailure != null) {
                throw beginFailure;
            }
            return new BufferingResultSetWriter(key, this::save);
        }

        @Override
        public UUID save(ResultSet set) {
            if (saveFailure != null) {
                throw saveFailure;
            }
            saved.add(set);
            return UUID.randomUUID();
        }
    }
}
