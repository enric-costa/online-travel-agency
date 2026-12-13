package com.ota.domain;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Property 3 of spec 015: whichever caller joins a flight (Leader or Follower), its Page equals the page a
 * reference model builds from the aggregated result: filtered, sorted by price then itinerary id and bounded
 * by the page size.
 */
class CachedFlightSearchFollowerPagePropertyTest {

    private static final Instant START = Instant.parse("2030-01-01T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(START, ZoneOffset.UTC);
    private static final ResultTtl TTL = new ResultTtl(Duration.ofMinutes(5), Duration.ofSeconds(30));
    private static final FlightSearch SEARCH = new FlightSearch("mad", "bcn", LocalDate.of(2030, 2, 1));
    private static final String[] CARRIERS = {"IB", "VY", "AF", "LH"};

    static LongStream seeds() {
        return LongStream.rangeClosed(1, 120);
    }

    /**
     * <b>Validates: Requirements 2.4</b>
     */
    @DisplayName("Feature: 015_cache_stampede_and_stale_policy, Property 3: A Follower's page equals the "
            + "reference page")
    @ParameterizedTest(name = "Feature: 015_cache_stampede_and_stale_policy, Property 3: A Follower's page equals "
            + "the reference page [seed={0}]")
    @MethodSource("seeds")
    void everyCallerGetsTheReferencePage(long seed) throws Exception {
        Random random = new Random(seed);
        // Few distinct prices make ties frequent, so the id tie-break is exercised.
        List<PricedItinerary> offers = IntStream.range(0, random.nextInt(30))
                .mapToObj(i -> itinerary("I-" + i, CARRIERS[random.nextInt(CARRIERS.length)],
                        1 + random.nextInt(8) * 10))
                .toList();
        AggregatedResult result = new AggregatedResult(offers, List.of(
                new ProviderOutcome(ProviderId.ALPHA, ProviderOutcome.Status.SUCCESS, Duration.ofMillis(10)),
                new ProviderOutcome(ProviderId.BETA, ProviderOutcome.Status.SUCCESS, Duration.ofMillis(20))));
        int pageSize = 1 + random.nextInt(6);
        int callers = 2 + random.nextInt(5);
        List<OfferFilter> filters = IntStream.range(0, callers).mapToObj(i -> randomFilter(random)).toList();

        FakeStore store = new FakeStore();
        CountDownLatch release = new CountDownLatch(1);
        FlightSearcher live = search -> {
            await(release);
            return result;
        };
        CachedFlightSearch cached = new CachedFlightSearch(live, store, TTL, pageSize, CLOCK,
                Duration.ZERO, Duration.ofSeconds(30));

        ExecutorService pool = Executors.newFixedThreadPool(callers);
        try {
            List<Future<SearchPage>> futures = filters.stream()
                    .map(filter -> pool.submit(() -> cached.firstPage(SEARCH, filter)))
                    .toList();
            // Every caller has missed once: they now race into the flight while the Leader is held.
            while (store.findReadyCalls.get() < callers) {
                Thread.sleep(1);
            }
            Thread.sleep(20);
            release.countDown();

            for (int i = 0; i < callers; i++) {
                SearchPage actual = futures.get(i).get(20, TimeUnit.SECONDS);
                OfferFilter filter = filters.get(i);
                List<PricedItinerary> matching = offers.stream().filter(filter::matches)
                        .sorted((a, b) -> {
                            int byPrice = a.finalPrice().amount().compareTo(b.finalPrice().amount());
                            return byPrice != 0 ? byPrice : a.itineraryId().compareTo(b.itineraryId());
                        })
                        .toList();
                List<PricedItinerary> expected = matching.stream().limit(pageSize).toList();

                assertThat(actual.offers()).as("offers of caller %d (seed %d)", i, seed).isEqualTo(expected);
                assertThat(actual.outcomes()).isEqualTo(result.outcomes());
                assertThat(actual.next().isPresent()).as("has next (seed %d)", seed)
                        .isEqualTo(matching.size() > pageSize);
                assertThat(actual.next().map(PageAnchor::filter)).isIn(Optional.empty(), Optional.of(filter));
                assertThat(actual.previous()).isEmpty();
                assertThat(actual.stale()).isFalse();
            }
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    private static OfferFilter randomFilter(Random random) {
        return new OfferFilter(
                random.nextBoolean() ? Optional.of(BigDecimal.valueOf(10 + random.nextInt(80))) : Optional.empty(),
                random.nextBoolean() ? Set.of(CARRIERS[random.nextInt(CARRIERS.length)]) : Set.of());
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("live search was never released");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static PricedItinerary itinerary(String id, String carrier, int price) {
        FlightSegment segment = new FlightSegment(carrier, carrier + " Air", carrier + "100", "MAD", "BCN",
                Instant.parse("2030-02-01T08:00:00Z"), Instant.parse("2030-02-01T10:00:00Z"));
        Money base = new Money(BigDecimal.valueOf(100, 2), "EUR");
        ProviderOffer offer = new ProviderOffer(ProviderId.ALPHA, "o-" + id, List.of(segment), base);
        return new PricedItinerary(id, offer, base, BigDecimal.ZERO,
                new Money(BigDecimal.valueOf(price * 100L, 2), "EUR"));
    }

    /** Thread-safe in-memory store that applies the filter on read, as the Postgres adapter does. */
    private static final class FakeStore implements ResultStore {
        final List<ResultSet> saved = new ArrayList<>();
        final List<UUID> ids = new ArrayList<>();
        final AtomicInteger findReadyCalls = new AtomicInteger();

        @Override
        public synchronized Optional<ReadySetRef> findReady(SearchKey key, Instant now) {
            findReadyCalls.incrementAndGet();
            for (int i = saved.size() - 1; i >= 0; i--) {
                if (saved.get(i).key().equals(key) && now.isBefore(saved.get(i).expiresAt())) {
                    return Optional.of(ref(i));
                }
            }
            return Optional.empty();
        }

        @Override
        public Optional<ReadySetRef> findStale(SearchKey key, Instant now, Duration window) {
            return Optional.empty();
        }

        @Override
        public synchronized Optional<ReadySetRef> findReadyById(UUID id, Instant now) {
            int i = ids.indexOf(id);
            return i < 0 ? Optional.empty() : Optional.of(ref(i));
        }

        private ReadySetRef ref(int i) {
            ResultSet set = saved.get(i);
            return new ReadySetRef(ids.get(i), set.outcomes(), set.offers().size(), set.expiresAt());
        }

        @Override
        public synchronized StoredPage readPage(ReadySetRef set, OfferFilter filter, Direction direction,
                Optional<SortPosition> from, int limit) {
            List<PricedItinerary> candidates = OfferOrder.firstOf(saved.get(ids.indexOf(set.id())).offers(),
                    Integer.MAX_VALUE).stream().filter(filter::matches).toList();
            return new StoredPage(candidates.subList(0, Math.min(limit, candidates.size())),
                    candidates.size() > limit);
        }

        @Override
        public ResultSetWriter begin(SearchKey key, java.time.Instant now) {
            return new BufferingResultSetWriter(key, this::save);
        }

        @Override
        public synchronized UUID save(ResultSet set) {
            saved.add(set);
            UUID id = UUID.randomUUID();
            ids.add(id);
            return id;
        }
    }
}
