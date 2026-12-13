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
 * Also checks the bound and order of Property 5 at decorator level.
 */
class CachedFlightSearchTest {

    private static final Instant START = Instant.parse("2030-01-01T00:00:00Z");
    private static final Duration COMPLETE_TTL = Duration.ofMinutes(5);
    private static final Duration PARTIAL_TTL = Duration.ofSeconds(30);
    private static final ResultTtl TTL = new ResultTtl(COMPLETE_TTL, PARTIAL_TTL);
    private static final FlightSearch SEARCH = new FlightSearch("mad", "bcn", LocalDate.of(2030, 2, 1));
    private static final int BOUND = 3;

    private final MutableClock clock = new MutableClock(START);
    private final FakeStore store = new FakeStore();
    private final FakeLive live = new FakeLive();
    private final CachedFlightSearch cached = new CachedFlightSearch(live, store, TTL, BOUND, clock);

    @Test
    @DisplayName("a hit answers from the store and calls no live search")
    void hitCallsNoProvider() {
        live.result = complete(offers(5));
        AggregatedResult first = cached.search(SEARCH);

        clock.advance(Duration.ofMinutes(1));
        AggregatedResult second = cached.search(SEARCH);

        assertThat(live.calls).isEqualTo(1);
        assertThat(second).isEqualTo(first);
        assertThat(second.outcomes()).isEqualTo(live.result.outcomes());
        assertThat(store.saved).hasSize(1);
    }

    @Test
    @DisplayName("a miss calls the live search once, saves the set and answers its first offers")
    void missCallsLiveOnceAndSaves() {
        live.result = complete(offers(5));

        AggregatedResult answer = cached.search(SEARCH);

        assertThat(live.calls).isEqualTo(1);
        assertThat(store.saved).hasSize(1);
        ResultSet saved = store.saved.getFirst();
        assertThat(saved.key()).isEqualTo(SearchKey.of(SEARCH));
        assertThat(saved.createdAt()).isEqualTo(START);
        assertThat(saved.expiresAt()).isEqualTo(START.plus(COMPLETE_TTL));
        assertThat(saved.offers()).isEqualTo(live.result.itineraries());
        assertThat(answer.itineraries()).isEqualTo(OfferOrder.firstOf(live.result.itineraries(), BOUND));
        assertThat(answer.outcomes()).isEqualTo(live.result.outcomes());
    }

    @Test
    @DisplayName("a partial result is saved with the partial TTL and keeps its statuses")
    void partialResultExpiresWithThePartialTtl() {
        live.result = new AggregatedResult(offers(2), List.of(
                outcome(ProviderId.ALPHA, ProviderOutcome.Status.SUCCESS),
                outcome(ProviderId.BETA, ProviderOutcome.Status.TIMED_OUT)));

        cached.search(SEARCH);

        assertThat(store.saved.getFirst().expiresAt()).isEqualTo(START.plus(PARTIAL_TTL));
        assertThat(cached.search(SEARCH).outcomes()).isEqualTo(live.result.outcomes());
        assertThat(live.calls).isEqualTo(1);
    }

    @Test
    @DisplayName("an expired set is a miss followed by a new save")
    void expiredSetIsAMissAndIsSavedAgain() {
        live.result = complete(offers(2));
        cached.search(SEARCH);

        clock.advance(COMPLETE_TTL.minusMillis(1));
        cached.search(SEARCH);
        assertThat(live.calls).as("still valid one millisecond before expiry").isEqualTo(1);

        clock.advance(Duration.ofMillis(1));
        cached.search(SEARCH);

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
        cached.search(SEARCH);

        clock.advance(PARTIAL_TTL);
        cached.search(SEARCH);

        assertThat(live.calls).isEqualTo(2);
        assertThat(store.saved).hasSize(2);
    }

    @Test
    @DisplayName("a total failure is returned unchanged and not saved")
    void totalFailureIsNotSaved() {
        live.result = new AggregatedResult(List.of(), List.of(
                outcome(ProviderId.ALPHA, ProviderOutcome.Status.FAILED),
                outcome(ProviderId.BETA, ProviderOutcome.Status.TIMED_OUT)));

        AggregatedResult answer = cached.search(SEARCH);

        assertThat(answer).isSameAs(live.result);
        assertThat(store.saved).isEmpty();
        cached.search(SEARCH);
        assertThat(live.calls).as("nothing was cached").isEqualTo(2);
    }

    @Test
    @DisplayName("a failing read is logged and the live search answers")
    void failingReadStillAnswers() {
        live.result = complete(offers(5));
        store.failReads = true;

        AggregatedResult answer = cached.search(SEARCH);

        assertThat(live.calls).isEqualTo(1);
        assertThat(answer.itineraries()).isEqualTo(OfferOrder.firstOf(live.result.itineraries(), BOUND));
        assertThat(store.saved).as("the answer is still saved").hasSize(1);
    }

    @Test
    @DisplayName("a failing page read after a hit falls back to the live search")
    void failingPageReadStillAnswers() {
        live.result = complete(offers(5));
        cached.search(SEARCH);
        store.failPages = true;

        AggregatedResult answer = cached.search(SEARCH);

        assertThat(live.calls).isEqualTo(2);
        assertThat(answer.itineraries()).hasSize(BOUND);
    }

    @Test
    @DisplayName("a failing save is logged and the first live offers answer")
    void failingSaveStillAnswers() {
        live.result = complete(offers(5));
        store.failSaves = true;

        AggregatedResult answer = cached.search(SEARCH);

        assertThat(answer.itineraries()).isEqualTo(OfferOrder.firstOf(live.result.itineraries(), BOUND));
        assertThat(answer.outcomes()).isEqualTo(live.result.outcomes());
        assertThat(store.saved).isEmpty();
    }

    @Test
    @DisplayName("a live search failure is not swallowed")
    void liveFailureIsRethrown() {
        live.failure = new IllegalStateException("boom");

        assertThatThrownBy(() -> cached.search(SEARCH)).isSameAs(live.failure);
        assertThat(store.saved).isEmpty();
    }

    /** <b>Validates: Requirements 6.1, 6.2, 6.3</b> at decorator level, on both the miss and the hit path. */
    @DisplayName("Feature: 012_cached_search_results, Property 5: Bounded order (decorator)")
    @ParameterizedTest(name = "Feature: 012_cached_search_results, Property 5: Bounded order (decorator) "
            + "[seed={0}]")
    @MethodSource("seeds")
    void missAndHitReturnTheBoundedPriceThenIdPrefix(long seed) {
        Random random = new Random(seed);
        int count = 1 + random.nextInt(40);
        int bound = 1 + random.nextInt(50);
        List<PricedItinerary> offers = new ArrayList<>(IntStream.range(0, count)
                .mapToObj(i -> itinerary(
                        (char) ('A' + random.nextInt(4)) + "-" + i, BigDecimal.valueOf(random.nextInt(8) * 10 + 5, 2)))
                .toList());
        Collections.shuffle(offers, random);
        FakeLive fakeLive = new FakeLive();
        fakeLive.result = complete(offers);
        FakeStore fakeStore = new FakeStore();
        CachedFlightSearch search = new CachedFlightSearch(fakeLive, fakeStore, TTL, bound, clock);

        List<PricedItinerary> expected = offers.stream()
                .sorted((a, b) -> {
                    int byPrice = a.finalPrice().amount().compareTo(b.finalPrice().amount());
                    return byPrice != 0 ? byPrice : a.itineraryId().compareTo(b.itineraryId());
                })
                .limit(bound)
                .toList();

        List<PricedItinerary> onMiss = search.search(SEARCH).itineraries();
        List<PricedItinerary> onHit = search.search(SEARCH).itineraries();

        assertThat(fakeLive.calls).isEqualTo(1);
        assertThat(onMiss).as("miss, %d offers, bound %d (seed %d)", count, bound, seed).isEqualTo(expected);
        assertThat(onHit).as("hit, %d offers, bound %d (seed %d)", count, bound, seed).isEqualTo(expected);
        assertThat(onMiss).hasSizeLessThanOrEqualTo(bound);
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
        public List<PricedItinerary> firstPage(ReadySetRef set, int limit) {
            if (failPages) {
                throw new IllegalStateException("page read failed");
            }
            return OfferOrder.firstOf(saved.get(ids.indexOf(set.id())).offers(), limit);
        }

        @Override
        public void save(ResultSet set) {
            if (failSaves) {
                throw new IllegalStateException("save failed");
            }
            saved.add(set);
            ids.add(UUID.randomUUID());
        }
    }
}
