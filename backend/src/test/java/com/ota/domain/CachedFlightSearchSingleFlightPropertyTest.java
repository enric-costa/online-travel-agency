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
import java.util.concurrent.CyclicBarrier;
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

/** Property 1 of spec 015: one live call per key under concurrency. */
class CachedFlightSearchSingleFlightPropertyTest {

    private static final int CASES = 120;
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final ResultTtl TTL = new ResultTtl(Duration.ofMinutes(5), Duration.ofSeconds(30));
    private static final FlightSearch SEARCH = new FlightSearch("mad", "bcn", LocalDate.of(2030, 2, 1));
    private static final String[] CARRIERS = {"IB", "VY", "AF", "LH"};

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 2.1, 2.2, 2.5, 2.6, 6.1</b>
     */
    @DisplayName("Feature: 015_cache_stampede_and_stale_policy, Property 1: One live call per key under concurrency")
    @ParameterizedTest(name = "Feature: 015_cache_stampede_and_stale_policy, Property 1: One live call per key "
            + "under concurrency [seed={0}]")
    @MethodSource("seeds")
    void oneLiveCallPerKeyUnderConcurrency(long seed) throws Exception {
        Random random = new Random(seed);
        int callers = 2 + random.nextInt(63);
        int pageSize = 1 + random.nextInt(6);
        List<PricedItinerary> offers = IntStream.range(0, random.nextInt(30))
                .mapToObj(i -> itinerary("I-" + i, CARRIERS[random.nextInt(CARRIERS.length)], 1 + random.nextInt(8) * 10))
                .toList();
        List<ProviderOutcome> outcomes = randomSuccessfulOutcomes(random);
        AggregatedResult aggregation = new AggregatedResult(offers, outcomes);
        List<OfferFilter> filters = IntStream.range(0, callers).mapToObj(i -> randomFilter(random)).toList();
        // A short pause inside the live search lets the other callers overlap with the flight.
        long pauseMillis = random.nextInt(15);

        AtomicInteger liveCalls = new AtomicInteger();
        FlightSearcher live = search -> {
            liveCalls.incrementAndGet();
            pause(pauseMillis);
            return aggregation;
        };
        CachedFlightSearch cached = new CachedFlightSearch(live, new SynchronizedStore(), TTL, pageSize, CLOCK,
                Duration.ZERO, Duration.ofSeconds(30));

        List<SearchPage> pages = runConcurrently(cached, filters);

        assertThat(liveCalls.get()).as("live calls for %d callers (seed %d)", callers, seed).isEqualTo(1);
        for (int i = 0; i < callers; i++) {
            OfferFilter filter = filters.get(i);
            List<PricedItinerary> expected = offers.stream().filter(filter::matches)
                    .sorted(OfferOrder.BY_PRICE_THEN_ID).limit(pageSize).toList();
            SearchPage page = pages.get(i);
            assertThat(page.offers()).as("offers of caller %d with %s (seed %d)", i, filter, seed).isEqualTo(expected);
            assertThat(page.outcomes()).as("outcomes of caller %d (seed %d)", i, seed).isEqualTo(outcomes);
            assertThat(page.stale()).isFalse();
        }
    }

    private static List<SearchPage> runConcurrently(CachedFlightSearch cached, List<OfferFilter> filters)
            throws Exception {
        int callers = filters.size();
        ExecutorService executor = Executors.newFixedThreadPool(callers);
        try {
            CyclicBarrier barrier = new CyclicBarrier(callers);
            List<Future<SearchPage>> futures = filters.stream()
                    .map(filter -> executor.submit(() -> {
                        barrier.await(30, TimeUnit.SECONDS);
                        return cached.firstPage(SEARCH, filter);
                    }))
                    .toList();
            List<SearchPage> pages = new ArrayList<>();
            for (Future<SearchPage> future : futures) {
                pages.add(future.get(60, TimeUnit.SECONDS));
            }
            return pages;
        } finally {
            executor.shutdownNow();
        }
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static OfferFilter randomFilter(Random random) {
        return new OfferFilter(
                random.nextBoolean() ? Optional.of(BigDecimal.valueOf(10 + random.nextInt(80))) : Optional.empty(),
                random.nextBoolean() ? Set.of(CARRIERS[random.nextInt(CARRIERS.length)]) : Set.of());
    }

    private static List<ProviderOutcome> randomSuccessfulOutcomes(Random random) {
        ProviderOutcome.Status[] statuses = ProviderOutcome.Status.values();
        List<ProviderOutcome> outcomes = new ArrayList<>();
        outcomes.add(new ProviderOutcome(ProviderId.ALPHA, ProviderOutcome.Status.SUCCESS,
                Duration.ofMillis(random.nextInt(1000))));
        IntStream.range(0, random.nextInt(3)).forEach(i -> outcomes.add(new ProviderOutcome(
                ProviderId.values()[random.nextInt(ProviderId.values().length)],
                statuses[random.nextInt(statuses.length)], Duration.ofMillis(random.nextInt(1000)))));
        return outcomes;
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
    private static final class SynchronizedStore implements ResultStore {
        private final List<ResultSet> saved = new ArrayList<>();
        private final List<UUID> ids = new ArrayList<>();

        @Override
        public synchronized Optional<ReadySetRef> findReady(SearchKey key, Instant now) {
            for (int i = saved.size() - 1; i >= 0; i--) {
                ResultSet set = saved.get(i);
                if (set.key().equals(key) && now.isBefore(set.expiresAt())) {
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
            return i < 0 || !now.isBefore(saved.get(i).expiresAt()) ? Optional.empty() : Optional.of(ref(i));
        }

        private ReadySetRef ref(int i) {
            ResultSet set = saved.get(i);
            return new ReadySetRef(ids.get(i), set.outcomes(), set.offers().size(), set.expiresAt());
        }

        @Override
        public synchronized StoredPage readPage(ReadySetRef set, OfferFilter filter, Direction direction,
                Optional<SortPosition> from, int limit) {
            List<PricedItinerary> candidates = saved.get(ids.indexOf(set.id())).offers().stream()
                    .filter(filter::matches).sorted(OfferOrder.BY_PRICE_THEN_ID).toList();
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
