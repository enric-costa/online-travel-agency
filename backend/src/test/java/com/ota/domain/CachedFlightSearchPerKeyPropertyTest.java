package com.ota.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class CachedFlightSearchPerKeyPropertyTest {

    private static final int CASES = 120;
    private static final Instant START = Instant.parse("2030-01-01T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(START, ZoneOffset.UTC);
    private static final ResultTtl TTL = new ResultTtl(Duration.ofMinutes(5), Duration.ofSeconds(30));
    private static final String[] AIRPORTS = {"MAD", "BCN", "LHR", "CDG", "JFK", "AMS"};

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * **Validates: Requirements 2.3**
     */
    @DisplayName("Feature: 015_cache_stampede_and_stale_policy, Property 2: Flights are per key")
    @ParameterizedTest(name = "Feature: 015_cache_stampede_and_stale_policy, Property 2: Flights are per key "
            + "[seed={0}]")
    @MethodSource("seeds")
    void liveSearcherIsCalledExactlyOncePerKey(long seed) throws Exception {
        Random random = new Random(seed);
        List<FlightSearch> searches = distinctSearches(random, 2 + random.nextInt(5));
        List<FlightSearch> requests = new ArrayList<>();
        searches.forEach(search -> IntStream.range(0, 2 + random.nextInt(7))
                .forEach(i -> requests.add(randomCase(search, random))));
        java.util.Collections.shuffle(requests, random);

        CountingLive live = new CountingLive(random.nextInt(5));
        CachedFlightSearch cached = new CachedFlightSearch(live, new SafeStore(), TTL, 3, CLOCK,
                Duration.ZERO, Duration.ofSeconds(30));

        ExecutorService pool = Executors.newFixedThreadPool(requests.size());
        try {
            CyclicBarrier barrier = new CyclicBarrier(requests.size());
            List<Future<SearchPage>> futures = requests.stream().map(search -> pool.submit(() -> {
                barrier.await();
                return cached.firstPage(search, OfferFilter.NONE);
            })).toList();
            for (Future<SearchPage> future : futures) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(live.calls.keySet()).as("keys searched for seed %d", seed)
                .containsExactlyInAnyOrderElementsOf(searches.stream().map(SearchKey::of).toList());
        assertThat(live.calls.values().stream().map(AtomicInteger::get))
                .as("calls per key for seed %d", seed).containsOnly(1);
    }

    private static List<FlightSearch> distinctSearches(Random random, int count) {
        List<FlightSearch> searches = new ArrayList<>();
        while (searches.size() < count) {
            FlightSearch candidate = new FlightSearch(AIRPORTS[random.nextInt(AIRPORTS.length)],
                    AIRPORTS[random.nextInt(AIRPORTS.length)], LocalDate.of(2030, 2, 1).plusDays(random.nextInt(3)));
            if (searches.stream().noneMatch(s -> SearchKey.of(s).equals(SearchKey.of(candidate)))) {
                searches.add(candidate);
            }
        }
        return searches;
    }

    /** The same key written with a different letter case, to show that case does not split a flight. */
    private static FlightSearch randomCase(FlightSearch search, Random random) {
        return random.nextBoolean() ? search
                : new FlightSearch(search.origin().toLowerCase(), search.destination().toLowerCase(), search.date());
    }

    private static final class CountingLive implements FlightSearcher {
        final Map<SearchKey, AtomicInteger> calls = new ConcurrentHashMap<>();
        private final long delayMillis;

        CountingLive(long delayMillis) {
            this.delayMillis = delayMillis;
        }

        @Override
        public AggregatedResult search(FlightSearch search) {
            calls.computeIfAbsent(SearchKey.of(search), k -> new AtomicInteger()).incrementAndGet();
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            return new AggregatedResult(List.of(), List.of(
                    new ProviderOutcome(ProviderId.values()[0], ProviderOutcome.Status.SUCCESS, Duration.ZERO)));
        }
    }

    /** Thread-safe in-memory store; the stored sets hold no offers. */
    private static final class SafeStore implements ResultStore {
        private final Map<UUID, ResultSet> byId = new ConcurrentHashMap<>();

        @Override
        public Optional<ReadySetRef> findReady(SearchKey key, Instant now) {
            return byId.entrySet().stream()
                    .filter(e -> e.getValue().key().equals(key) && now.isBefore(e.getValue().expiresAt()))
                    .findFirst().map(e -> ref(e.getKey(), e.getValue()));
        }

        @Override
        public Optional<ReadySetRef> findStale(SearchKey key, Instant now, Duration window) {
            return Optional.empty();
        }

        @Override
        public Optional<ReadySetRef> findReadyById(UUID id, Instant now) {
            return Optional.ofNullable(byId.get(id)).filter(s -> now.isBefore(s.expiresAt())).map(s -> ref(id, s));
        }

        @Override
        public StoredPage readPage(ReadySetRef set, OfferFilter filter, Direction direction,
                Optional<SortPosition> from, int limit) {
            return new StoredPage(List.of(), false);
        }

        @Override
        public ResultSetWriter begin(SearchKey key, java.time.Instant now) {
            return new BufferingResultSetWriter(key, this::save);
        }

        @Override
        public UUID save(ResultSet set) {
            UUID id = UUID.randomUUID();
            byId.put(id, set);
            return id;
        }

        private static ReadySetRef ref(UUID id, ResultSet set) {
            return new ReadySetRef(id, set.outcomes(), set.offers().size(), set.expiresAt());
        }
    }
}
