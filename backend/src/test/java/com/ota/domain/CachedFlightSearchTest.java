package com.ota.domain;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Examples for {@link CachedFlightSearch} over a fake store, a counting fake live search and a controllable clock.
 * Also checks the pageSize and order of Property 5 at decorator level.
 */
class CachedFlightSearchTest {

    private static final Instant START = Instant.parse("2030-01-01T00:00:00Z");
    private static final Duration COMPLETE_TTL = Duration.ofMinutes(5);
    private static final Duration PARTIAL_TTL = Duration.ofSeconds(30);
    private static final ResultTtl TTL = new ResultTtl(COMPLETE_TTL, PARTIAL_TTL);
    private static final FlightSearch SEARCH = new FlightSearch("mad", "bcn", LocalDate.of(2030, 2, 1));
    private static final int PAGE_SIZE = 3;

    private final MutableClock clock = new MutableClock(START);
    private final FakeStore store = new FakeStore();
    private final FakeLive live = new FakeLive();
    private final CachedFlightSearch cached = new CachedFlightSearch(live, store, TTL, PAGE_SIZE, clock);

    @Test
    @DisplayName("a hit answers from the store and calls no live search")
    void hitCallsNoProvider() {
        live.result = complete(offers(5));
        SearchPage first = cached.firstPage(SEARCH, OfferFilter.NONE);

        clock.advance(Duration.ofMinutes(1));
        SearchPage second = cached.firstPage(SEARCH, OfferFilter.NONE);

        assertThat(live.calls).isEqualTo(1);
        assertThat(second.offers()).isEqualTo(first.offers());
        assertThat(second.outcomes()).isEqualTo(live.result.outcomes());
        assertThat(store.saved).hasSize(1);
    }

    @Test
    @DisplayName("one INFO line per search names the answer source: live when the set cannot start, store otherwise")
    void logsTheAnswerSource() {
        live.result = complete(offers(5));
        store.failBegins = true;
        java.util.logging.Logger logger = java.util.logging.Logger.getLogger(CachedFlightSearch.class.getName());
        List<java.util.logging.LogRecord> records = new java.util.concurrent.CopyOnWriteArrayList<>();
        java.util.logging.Handler handler = new java.util.logging.Handler() {
            @Override
            public void publish(java.util.logging.LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        java.util.logging.Level previous = logger.getLevel();
        logger.setLevel(java.util.logging.Level.ALL);
        logger.addHandler(handler);
        try {
            cached.firstPage(SEARCH, OfferFilter.NONE);
            cached.firstPage(SEARCH, OfferFilter.NONE);
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previous);
        }

        List<java.util.logging.LogRecord> infos = records.stream()
                .filter(r -> r.getLevel() == java.util.logging.Level.INFO).toList();
        assertThat(infos).hasSize(2);
        assertThat(infos.get(0).getMessage()).contains("source=live");
        assertThat(infos.get(1).getMessage()).contains("source=store");
    }

    @Test
    @DisplayName("a miss calls the live search once, saves the set and answers its first offers")
    void missCallsLiveOnceAndSaves() {
        live.result = complete(offers(5));

        SearchPage answer = cached.firstPage(SEARCH, OfferFilter.NONE);

        assertThat(live.calls).isEqualTo(1);
        assertThat(store.saved).hasSize(1);
        ResultSet saved = store.saved.getFirst();
        assertThat(saved.key()).isEqualTo(SearchKey.of(SEARCH));
        assertThat(saved.createdAt()).isEqualTo(START);
        assertThat(saved.expiresAt()).isEqualTo(START.plus(COMPLETE_TTL));
        assertThat(saved.offers()).isEqualTo(live.result.itineraries());
        assertThat(answer.offers()).isEqualTo(OfferOrder.firstOf(live.result.itineraries(), PAGE_SIZE));
        assertThat(answer.outcomes()).isEqualTo(live.result.outcomes());
    }

    @Test
    @DisplayName("a partial result is saved with the partial TTL and keeps its statuses")
    void partialResultExpiresWithThePartialTtl() {
        live.result = new AggregatedResult(offers(2), List.of(
                outcome(ProviderId.ALPHA, ProviderOutcome.Status.SUCCESS),
                outcome(ProviderId.BETA, ProviderOutcome.Status.TIMED_OUT)));

        cached.firstPage(SEARCH, OfferFilter.NONE);

        assertThat(store.saved.getFirst().expiresAt()).isEqualTo(START.plus(PARTIAL_TTL));
        assertThat(cached.firstPage(SEARCH, OfferFilter.NONE).outcomes()).isEqualTo(live.result.outcomes());
        assertThat(live.calls).isEqualTo(1);
    }

    @Test
    @DisplayName("an expired set is a miss followed by a new save")
    void expiredSetIsAMissAndIsSavedAgain() {
        live.result = complete(offers(2));
        cached.firstPage(SEARCH, OfferFilter.NONE);

        clock.advance(COMPLETE_TTL.minusMillis(1));
        cached.firstPage(SEARCH, OfferFilter.NONE);
        assertThat(live.calls).as("still valid one millisecond before expiry").isEqualTo(1);

        clock.advance(Duration.ofMillis(1));
        cached.firstPage(SEARCH, OfferFilter.NONE);

        assertThat(live.calls).isEqualTo(2);
        assertThat(store.saved).hasSize(2);
        assertThat(store.saved.get(1).createdAt()).isEqualTo(START.plus(COMPLETE_TTL));
        assertThat(store.saved.get(1).expiresAt()).isEqualTo(START.plus(COMPLETE_TTL).plus(COMPLETE_TTL));
    }

    @Test
    @DisplayName("a partial set expires sooner than a complete one")
    void partialSetExpiresAfterThePartialTtl() {
        live.result = new AggregatedResult(offers(2), List.of(
                outcome(ProviderId.ALPHA, ProviderOutcome.Status.SUCCESS),
                outcome(ProviderId.GAMMA, ProviderOutcome.Status.FAILED)));
        cached.firstPage(SEARCH, OfferFilter.NONE);

        clock.advance(PARTIAL_TTL);
        cached.firstPage(SEARCH, OfferFilter.NONE);

        assertThat(live.calls).isEqualTo(2);
        assertThat(store.saved).hasSize(2);
    }

    @Test
    @DisplayName("a total failure is returned unchanged and not saved")
    void totalFailureIsNotSaved() {
        live.result = new AggregatedResult(List.of(), List.of(
                outcome(ProviderId.ALPHA, ProviderOutcome.Status.FAILED),
                outcome(ProviderId.BETA, ProviderOutcome.Status.TIMED_OUT)));

        SearchPage answer = cached.firstPage(SEARCH, OfferFilter.NONE);

        assertThat(answer.offers()).isEmpty();
        assertThat(answer.outcomes()).isEqualTo(live.result.outcomes());
        assertThat(answer.next()).isEmpty();
        assertThat(answer.previous()).isEmpty();
        assertThat(store.saved).isEmpty();
        cached.firstPage(SEARCH, OfferFilter.NONE);
        assertThat(live.calls).as("nothing was cached").isEqualTo(2);
    }

    @Test
    @DisplayName("a failing read is logged and the live search answers")
    void failingReadStillAnswers() {
        live.result = complete(offers(5));
        store.failReads = true;

        SearchPage answer = cached.firstPage(SEARCH, OfferFilter.NONE);

        assertThat(live.calls).isEqualTo(1);
        assertThat(answer.offers()).isEqualTo(OfferOrder.firstOf(live.result.itineraries(), PAGE_SIZE));
        assertThat(store.saved).as("the answer is still saved").hasSize(1);
    }

    @Test
    @DisplayName("a failing page read of a stored set raises PageUnavailableException")
    void failingPageReadIsUnavailable() {
        live.result = complete(offers(5));
        cached.firstPage(SEARCH, OfferFilter.NONE);
        store.failPages = true;

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> cached.firstPage(SEARCH, OfferFilter.NONE))
                .isInstanceOf(PageUnavailableException.class);
        assertThat(live.calls).isEqualTo(1);
    }

    @Test
    @DisplayName("a failing save is logged and the first live offers answer")
    void failingSaveStillAnswers() {
        live.result = complete(offers(5));
        store.failBegins = true;
        store.failSaves = true;

        SearchPage answer = cached.firstPage(SEARCH, OfferFilter.NONE);

        assertThat(answer.offers()).isEqualTo(OfferOrder.firstOf(live.result.itineraries(), PAGE_SIZE));
        assertThat(answer.outcomes()).isEqualTo(live.result.outcomes());
        assertThat(store.saved).isEmpty();
    }

    @Test
    @DisplayName("a live search failure is not swallowed")
    void liveFailureIsRethrown() {
        live.failure = new IllegalStateException("boom");
        store.failBegins = true;

        assertThatThrownBy(() -> cached.firstPage(SEARCH, OfferFilter.NONE)).isSameAs(live.failure);
        assertThat(store.saved).isEmpty();
    }

    @Test
    @DisplayName("a failure after the set started aborts it and answers PageUnavailableException")
    void failureAfterBeginAbortsAndIsUnavailable() {
        live.failure = new IllegalStateException("boom");

        assertThatThrownBy(() -> cached.firstPage(SEARCH, OfferFilter.NONE))
                .isInstanceOf(PageUnavailableException.class)
                .hasCause(live.failure);
        assertThat(store.lastWriter.aborted()).isTrue();
        assertThat(store.saved).isEmpty();
    }

    @Test
    @DisplayName("a failing completion aborts the set and answers PageUnavailableException")
    void failingCompletionAbortsAndIsUnavailable() {
        live.result = complete(offers(5));
        store.failSaves = true;

        assertThatThrownBy(() -> cached.firstPage(SEARCH, OfferFilter.NONE))
                .isInstanceOf(PageUnavailableException.class);
        assertThat(store.lastWriter.aborted()).isTrue();
    }

    @Test
    @DisplayName("a total failure aborts the set")
    void totalFailureAbortsTheSet() {
        live.result = new AggregatedResult(List.of(), List.of(
                outcome(ProviderId.ALPHA, ProviderOutcome.Status.FAILED)));

        cached.firstPage(SEARCH, OfferFilter.NONE);

        assertThat(store.lastWriter.aborted()).isTrue();
    }

    @Test
    @DisplayName("a miss with more offers than a page returns a next anchor on the saved set and no previous")
    void missBuildsNextAnchorFromTheSavedId() {
        live.result = complete(offers(5));

        SearchPage page = cached.firstPage(SEARCH, OfferFilter.NONE);

        List<PricedItinerary> sorted = OfferOrder.firstOf(live.result.itineraries(), 5);
        assertThat(page.previous()).isEmpty();
        assertThat(page.next()).contains(new PageAnchor(store.ids.getFirst(), SearchKey.of(SEARCH),
                Direction.FORWARD, SortPosition.of(sorted.get(PAGE_SIZE - 1)), OfferFilter.NONE));
    }

    @Test
    @DisplayName("a miss that fits one page has no cursors")
    void missWithOnePageHasNoCursors() {
        live.result = complete(offers(PAGE_SIZE));

        SearchPage page = cached.firstPage(SEARCH, OfferFilter.NONE);

        assertThat(page.offers()).hasSize(PAGE_SIZE);
        assertThat(page.next()).isEmpty();
        assertThat(page.previous()).isEmpty();
    }

    @Test
    @DisplayName("a failed save leaves the first page without a next cursor")
    void failedSaveHasNoNextCursor() {
        live.result = complete(offers(5));
        store.failBegins = true;
        store.failSaves = true;

        assertThat(cached.firstPage(SEARCH, OfferFilter.NONE).next()).isEmpty();
    }

    @Test
    @DisplayName("a hit has a next anchor when more offers exist and never a previous one")
    void hitBuildsNextAnchor() {
        live.result = complete(offers(5));
        cached.firstPage(SEARCH, OfferFilter.NONE);

        SearchPage page = cached.firstPage(SEARCH, OfferFilter.NONE);

        assertThat(page.previous()).isEmpty();
        assertThat(page.next()).isPresent();
        assertThat(page.next().get().resultSetId()).isEqualTo(store.ids.getFirst());
    }

    @Test
    @DisplayName("following next and previous anchors walks the set both ways without calling live")
    void pagesWalkBothWays() {
        live.result = complete(offers(8));
        List<PricedItinerary> sorted = OfferOrder.firstOf(live.result.itineraries(), 8);
        SearchPage first = cached.firstPage(SEARCH, OfferFilter.NONE);

        SearchPage second = cached.page(SEARCH, first.next().orElseThrow());
        SearchPage third = cached.page(SEARCH, second.next().orElseThrow());
        SearchPage back = cached.page(SEARCH, third.previous().orElseThrow());

        assertThat(second.offers()).isEqualTo(sorted.subList(3, 6));
        assertThat(third.offers()).isEqualTo(sorted.subList(6, 8));
        assertThat(third.next()).isEmpty();
        assertThat(back.offers()).isEqualTo(second.offers());
        assertThat(back.next()).isEqualTo(second.next());
        assertThat(back.previous()).isEqualTo(second.previous());
        SearchPage start = cached.page(SEARCH, back.previous().orElseThrow());
        assertThat(start.offers()).isEqualTo(first.offers());
        assertThat(start.previous()).as("no more pages before the first").isEmpty();
        assertThat(start.next()).isPresent();
        assertThat(live.calls).isEqualTo(1);
        assertThat(second.outcomes()).isEqualTo(live.result.outcomes());
    }

    @Test
    @DisplayName("an absent or expired set is ResultSetExpiredException")
    void expiredSetIsGone() {
        live.result = complete(offers(5));
        PageAnchor next = cached.firstPage(SEARCH, OfferFilter.NONE).next().orElseThrow();
        PageAnchor unknown = new PageAnchor(UUID.randomUUID(), next.key(), next.direction(), next.position(), OfferFilter.NONE);

        assertThatThrownBy(() -> cached.page(SEARCH, unknown)).isInstanceOf(ResultSetExpiredException.class);
        clock.advance(COMPLETE_TTL);
        assertThatThrownBy(() -> cached.page(SEARCH, next)).isInstanceOf(ResultSetExpiredException.class);
        assertThat(live.calls).isEqualTo(1);
    }

    @Test
    @DisplayName("a store failure on a page is PageUnavailableException with the cause")
    void storeFailureOnPageIsUnavailable() {
        live.result = complete(offers(5));
        PageAnchor next = cached.firstPage(SEARCH, OfferFilter.NONE).next().orElseThrow();
        store.failPages = true;

        assertThatThrownBy(() -> cached.page(SEARCH, next))
                .isInstanceOf(PageUnavailableException.class)
                .hasCauseInstanceOf(IllegalStateException.class);
        assertThat(live.calls).isEqualTo(1);
    }

    /** <b>Validates: Requirements 6.1, 6.2, 6.3</b> at decorator level, on both the miss and the hit path. */
    @DisplayName("Feature: 012_cached_search_results, Property 5: Bounded order (decorator)")
    @ParameterizedTest(name = "Feature: 012_cached_search_results, Property 5: Bounded order (decorator) "
            + "[seed={0}]")
    @MethodSource("seeds")
    void missAndHitReturnTheBoundedPriceThenIdPrefix(long seed) {
        Random random = new Random(seed);
        int count = 1 + random.nextInt(40);
        int pageSize = 1 + random.nextInt(50);
        List<PricedItinerary> offers = new ArrayList<>(IntStream.range(0, count)
                .mapToObj(i -> itinerary(
                        (char) ('A' + random.nextInt(4)) + "-" + i, BigDecimal.valueOf(random.nextInt(8) * 10 + 5, 2)))
                .toList());
        Collections.shuffle(offers, random);
        FakeLive fakeLive = new FakeLive();
        fakeLive.result = complete(offers);
        FakeStore fakeStore = new FakeStore();
        CachedFlightSearch search = new CachedFlightSearch(fakeLive, fakeStore, TTL, pageSize, clock);

        List<PricedItinerary> expected = offers.stream()
                .sorted((a, b) -> {
                    int byPrice = a.finalPrice().amount().compareTo(b.finalPrice().amount());
                    return byPrice != 0 ? byPrice : a.itineraryId().compareTo(b.itineraryId());
                })
                .limit(pageSize)
                .toList();

        List<PricedItinerary> onMiss = search.firstPage(SEARCH, OfferFilter.NONE).offers();
        List<PricedItinerary> onHit = search.firstPage(SEARCH, OfferFilter.NONE).offers();

        assertThat(fakeLive.calls).isEqualTo(1);
        assertThat(onMiss).as("miss, %d offers, pageSize %d (seed %d)", count, pageSize, seed).isEqualTo(expected);
        assertThat(onHit).as("hit, %d offers, pageSize %d (seed %d)", count, pageSize, seed).isEqualTo(expected);
        assertThat(onMiss).hasSizeLessThanOrEqualTo(pageSize);
    }

    @Test
    @DisplayName("an empty set has no cursors, on the miss and on the hit")
    void emptySetHasNoCursors() {
        live.result = complete(List.of());

        SearchPage miss = cached.firstPage(SEARCH, OfferFilter.NONE);
        SearchPage hit = cached.firstPage(SEARCH, OfferFilter.NONE);

        assertThat(live.calls).isEqualTo(1);
        for (SearchPage page : List.of(miss, hit)) {
            assertThat(page.offers()).isEmpty();
            assertThat(page.next()).isEmpty();
            assertThat(page.previous()).isEmpty();
            assertThat(page.outcomes()).isEqualTo(live.result.outcomes());
        }
    }

    @Test
    @DisplayName("a set that is an exact multiple of the page size ends without a next cursor")
    void exactMultipleEndsWithoutNext() {
        live.result = complete(offers(2 * PAGE_SIZE));
        SearchPage first = cached.firstPage(SEARCH, OfferFilter.NONE);

        SearchPage last = cached.page(SEARCH, first.next().orElseThrow());

        assertThat(last.offers()).hasSize(PAGE_SIZE);
        assertThat(last.next()).isEmpty();
        assertThat(last.previous()).isPresent();
    }

    @Test
    @DisplayName("a page does not run the live search even when the set is gone")
    void pageNeverCallsLive() {
        live.result = complete(offers(5));
        PageAnchor next = cached.firstPage(SEARCH, OfferFilter.NONE).next().orElseThrow();
        clock.advance(COMPLETE_TTL);

        assertThatThrownBy(() -> cached.page(SEARCH, next)).isInstanceOf(ResultSetExpiredException.class);
        assertThat(live.calls).isEqualTo(1);
    }

    /**
     * <b>Validates: Requirements 3.1, 4.2, 5.1</b>. The first Page on a miss plus the Pages reached through the
     * Next anchors are the whole sorted result, each offer once.
     */
    @DisplayName("Feature: 013_keyset_pagination, Property 4: First Page is consistent with the stored pages")
    @ParameterizedTest(name = "Feature: 013_keyset_pagination, Property 4: First Page is consistent with the "
            + "stored pages [seed={0}]")
    @MethodSource("seeds")
    void firstPageAndNextPagesAreTheWholeSortedResult(long seed) {
        Random random = new Random(seed);
        int count = random.nextInt(60);
        int pageSize = 1 + random.nextInt(25);
        List<PricedItinerary> offers = new ArrayList<>(IntStream.range(0, count)
                .mapToObj(i -> itinerary("I-" + i, BigDecimal.valueOf(random.nextInt(6) * 10 + 5, 2)))
                .toList());
        Collections.shuffle(offers, random);
        FakeLive fakeLive = new FakeLive();
        fakeLive.result = complete(offers);
        CachedFlightSearch search = new CachedFlightSearch(fakeLive, new FakeStore(), TTL, pageSize, clock);

        List<PricedItinerary> collected = new ArrayList<>();
        SearchPage page = search.firstPage(SEARCH, OfferFilter.NONE);
        assertThat(page.previous()).isEmpty();
        collected.addAll(page.offers());
        int pages = 1;
        while (page.next().isPresent()) {
            assertThat(page.offers()).as("only the last page may be short (seed %d)", seed).hasSize(pageSize);
            page = search.page(SEARCH, page.next().get());
            collected.addAll(page.offers());
            pages++;
        }

        List<PricedItinerary> expected = OfferOrder.firstOf(offers, Integer.MAX_VALUE);
        assertThat(collected).as("%d offers, pageSize %d (seed %d)", count, pageSize, seed).isEqualTo(expected);
        assertThat(collected).doesNotHaveDuplicates();
        assertThat(pages).isEqualTo(Math.max(1, (count + pageSize - 1) / pageSize));
        assertThat(fakeLive.calls).isEqualTo(1);
    }

    /**
     * <b>Validates: Requirements 7.1, 7.2, 7.5</b>. An anchor is served iff the set is ready and the instant is
     * before its expiry; otherwise ResultSetExpiredException and no provider call.
     */
    @DisplayName("Feature: 013_keyset_pagination, Property 7: Expiry follows the clock for cursors")
    @ParameterizedTest(name = "Feature: 013_keyset_pagination, Property 7: Expiry follows the clock for cursors "
            + "[seed={0}]")
    @MethodSource("seeds")
    void anchorIsServedIffTheSetIsReadyAndNotExpired(long seed) {
        Random random = new Random(seed);
        boolean partial = random.nextBoolean();
        Duration ttl = partial ? PARTIAL_TTL : COMPLETE_TTL;
        MutableClock localClock = new MutableClock(START);
        FakeLive fakeLive = new FakeLive();
        List<PricedItinerary> offers = offers(PAGE_SIZE + 1 + random.nextInt(10));
        fakeLive.result = partial
                ? new AggregatedResult(offers, List.of(
                        outcome(ProviderId.ALPHA, ProviderOutcome.Status.SUCCESS),
                        outcome(ProviderId.BETA, ProviderOutcome.Status.TIMED_OUT)))
                : complete(offers);
        CachedFlightSearch search = new CachedFlightSearch(fakeLive, new FakeStore(), TTL, PAGE_SIZE, localClock);
        PageAnchor anchor = search.firstPage(SEARCH, OfferFilter.NONE).next().orElseThrow();
        boolean unknownSet = random.nextInt(5) == 0;
        PageAnchor used = unknownSet
                ? new PageAnchor(UUID.randomUUID(), anchor.key(), anchor.direction(), anchor.position(), OfferFilter.NONE)
                : anchor;
        // Offsets cover before, exactly at and after the expiry instant.
        long offsetMillis = ttl.toMillis() + random.nextInt(2001) - 1000;
        localClock.advance(Duration.ofMillis(offsetMillis));
        boolean expected = !unknownSet && offsetMillis < ttl.toMillis();

        if (expected) {
            assertThat(search.page(SEARCH, used).offers()).as("seed %d", seed).isNotEmpty();
        } else {
            assertThatThrownBy(() -> search.page(SEARCH, used))
                    .as("offset %d ms, ttl %s, unknown set %s (seed %d)", offsetMillis, ttl, unknownSet, seed)
                    .isInstanceOf(ResultSetExpiredException.class);
        }
        assertThat(fakeLive.calls).as("no provider call (seed %d)", seed).isEqualTo(1);
    }

    static LongStream seeds() {
        return LongStream.rangeClosed(1, 100);
    }

    private static List<PricedItinerary> offers(int count) {
        // Descending prices in id order, so the expected order differs from the input order.
        return IntStream.range(0, count)
                .mapToObj(i -> itinerary("I-" + i, BigDecimal.valueOf((count - i) * 10L, 2)))
                .toList();
    }

    private static AggregatedResult complete(List<PricedItinerary> offers) {
        return new AggregatedResult(offers, List.of(
                outcome(ProviderId.ALPHA, ProviderOutcome.Status.SUCCESS),
                outcome(ProviderId.BETA, ProviderOutcome.Status.SUCCESS),
                outcome(ProviderId.GAMMA, ProviderOutcome.Status.SUCCESS)));
    }

    private static ProviderOutcome outcome(ProviderId provider, ProviderOutcome.Status status) {
        return new ProviderOutcome(provider, status, Duration.ofMillis(120));
    }

    private static PricedItinerary itinerary(String id, BigDecimal finalAmount) {
        FlightSegment segment = new FlightSegment("IB", "Iberia", "IB100", "MAD", "BCN",
                Instant.parse("2030-02-01T08:00:00Z"), Instant.parse("2030-02-01T10:00:00Z"));
        Money base = new Money(BigDecimal.valueOf(100, 2), "EUR");
        ProviderOffer offer = new ProviderOffer(ProviderId.ALPHA, "o-" + id, List.of(segment), base);
        return new PricedItinerary(id, offer, base, BigDecimal.ZERO, new Money(finalAmount, "EUR"));
    }

    /** A clock that only moves when the test advances it. */
    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private static final class FakeLive implements FlightSearcher {
        AggregatedResult result;
        RuntimeException failure;
        int calls;

        @Override
        public AggregatedResult search(FlightSearch search) {
            calls++;
            if (failure != null) {
                throw failure;
            }
            return result;
        }
    }

    /** In-memory store: a set is ready while the clock passed to {@code findReady} is before its expiry. */
    private static final class FakeStore implements ResultStore {
        final List<ResultSet> saved = new ArrayList<>();
        final List<UUID> ids = new ArrayList<>();
        boolean failReads;
        boolean failPages;
        boolean failSaves;
        boolean failBegins;
        BufferingResultSetWriter lastWriter;

        @Override
        public Optional<ReadySetRef> findReady(SearchKey key, Instant now) {
            if (failReads) {
                throw new IllegalStateException("read failed");
            }
            for (int i = saved.size() - 1; i >= 0; i--) {
                ResultSet set = saved.get(i);
                if (set.key().equals(key) && now.isBefore(set.expiresAt())) {
                    return Optional.of(new ReadySetRef(ids.get(i), set.outcomes(), set.offers().size(),
                            set.expiresAt()));
                }
            }
            return Optional.empty();
        }

        @Override
        public Optional<ReadySetRef> findStale(SearchKey key, Instant now, java.time.Duration window) {
            for (int i = saved.size() - 1; i >= 0; i--) {
                ResultSet set = saved.get(i);
                if (set.key().equals(key) && !now.isBefore(set.expiresAt())
                        && set.expiresAt().isAfter(now.minus(window))) {
                    return Optional.of(new ReadySetRef(ids.get(i), set.outcomes(), set.offers().size(),
                            set.expiresAt()));
                }
            }
            return Optional.empty();
        }

        @Override
        public Optional<ReadySetRef> findReadyById(UUID id, Instant now) {
            int i = ids.indexOf(id);
            if (i < 0 || !now.isBefore(saved.get(i).expiresAt())) {
                return Optional.empty();
            }
            ResultSet set = saved.get(i);
            return Optional.of(new ReadySetRef(id, set.outcomes(), set.offers().size(), set.expiresAt()));
        }

        @Override
        public StoredPage readPage(ReadySetRef set, OfferFilter filter, Direction direction, Optional<SortPosition> from, int limit) {
            if (failPages) {
                throw new IllegalStateException("page read failed");
            }
            List<PricedItinerary> sorted = OfferOrder.firstOf(saved.get(ids.indexOf(set.id())).offers(),
                    Integer.MAX_VALUE);
            boolean forward = direction == Direction.FORWARD;
            List<PricedItinerary> candidates = sorted.stream()
                    .filter(o -> from.isEmpty() || (forward
                            ? compare(o, from.get()) > 0
                            : compare(o, from.get()) < 0))
                    .toList();
            List<PricedItinerary> page = forward
                    ? candidates.subList(0, Math.min(limit, candidates.size()))
                    : candidates.subList(Math.max(0, candidates.size() - limit), candidates.size());
            return new StoredPage(page, candidates.size() > limit);
        }

        /** Prices are compared with compareTo: positions are not scale-normalised. */
        private static int compare(PricedItinerary offer, SortPosition position) {
            int byPrice = offer.finalPrice().amount().compareTo(position.price());
            return byPrice != 0 ? byPrice : offer.itineraryId().compareTo(position.itineraryId());
        }

        @Override
        public ResultSetWriter begin(SearchKey key, java.time.Instant now) {
            if (failBegins) {
                throw new IllegalStateException("begin failed");
            }
            lastWriter = new BufferingResultSetWriter(key, this::save);
            return lastWriter;
        }

        @Override
        public UUID save(ResultSet set) {
            if (failSaves) {
                throw new IllegalStateException("save failed");
            }
            saved.add(set);
            UUID id = UUID.randomUUID();
            ids.add(id);
            return id;
        }
    }
}
