package com.ota.domain;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Random;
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

class CachedFlightSearchSharedFailurePropertyTest {

    private static final int CASES = 120;
    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");
    private static final FlightSearch SEARCH = new FlightSearch("MAD", "BCN", LocalDate.of(2030, 2, 1));

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 2.7, 3.1, 3.2, 3.3, 4.3</b>
     */
    @DisplayName("Feature: 015_cache_stampede_and_stale_policy, Property 4: Failures are shared and never stored")
    @ParameterizedTest(name = "Feature: 015_cache_stampede_and_stale_policy, Property 4: Failures are shared and "
            + "never stored [seed={0}]")
    @MethodSource("seeds")
    void failuresAreSharedAndNeverStored(long seed) throws Exception {
        Random random = new Random(seed);
        ProviderOutcome.Status[] failing = {ProviderOutcome.Status.FAILED, ProviderOutcome.Status.TIMED_OUT};
        ProviderId[] providers = ProviderId.values();
        List<ProviderOutcome> outcomes = IntStream.range(0, 1 + random.nextInt(5))
                .mapToObj(i -> new ProviderOutcome(providers[random.nextInt(providers.length)],
                        failing[random.nextInt(failing.length)], Duration.ofMillis(random.nextInt(5_000))))
                .toList();
        int searches = 1 + random.nextInt(24);
        Duration staleWindow = random.nextBoolean() ? Duration.ZERO : Duration.ofMinutes(1 + random.nextInt(30));

        CountingLive live = new CountingLive(new AggregatedResult(List.of(), outcomes));
        EmptyStore store = new EmptyStore();
        CachedFlightSearch cached = new CachedFlightSearch(live, store,
                new ResultTtl(Duration.ofMinutes(5), Duration.ofSeconds(30)), 5,
                Clock.fixed(NOW, ZoneOffset.UTC), staleWindow, Duration.ofSeconds(30));

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(searches);
        try {
            List<Future<SearchPage>> futures = new ArrayList<>();
            for (int i = 0; i < searches; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return cached.firstPage(SEARCH, OfferFilter.NONE);
                }));
            }
            start.countDown();
            for (Future<SearchPage> future : futures) {
                SearchPage page = future.get(20, TimeUnit.SECONDS);
                assertThat(page.offers()).as("offers for seed %d", seed).isEmpty();
                assertThat(page.outcomes()).as("outcomes for seed %d", seed).isEqualTo(outcomes);
                assertThat(page.next()).isEmpty();
                assertThat(page.previous()).isEmpty();
                assertThat(page.stale()).as("no stale set exists for seed %d", seed).isFalse();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(store.saves.get()).as("no save for seed %d", seed).isZero();
        int callsAfterBurst = live.calls.get();
        assertThat(callsAfterBurst).as("live calls for seed %d", seed).isBetween(1, searches);

        SearchPage later = cached.firstPage(SEARCH, OfferFilter.NONE);
        assertThat(later.outcomes()).isEqualTo(outcomes);
        assertThat(live.calls.get()).as("a later search aggregates again for seed %d", seed)
                .isEqualTo(callsAfterBurst + 1);
        assertThat(store.saves.get()).isZero();
    }

    private static final class CountingLive implements FlightSearcher {
        final AtomicInteger calls = new AtomicInteger();
        private final AggregatedResult result;

        CountingLive(AggregatedResult result) {
            this.result = result;
        }

        @Override
        public AggregatedResult search(FlightSearch search) {
            calls.incrementAndGet();
            try {
                Thread.sleep(15);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SearchInterruptedException("interrupted", e);
            }
            return result;
        }
    }

    /** A store that holds nothing and counts saves. */
    private static final class EmptyStore implements ResultStore {
        final AtomicInteger saves = new AtomicInteger();

        @Override
        public Optional<ReadySetRef> findReady(SearchKey key, Instant now) {
            return Optional.empty();
        }

        @Override
        public Optional<ReadySetRef> findStale(SearchKey key, Instant now, Duration window) {
            return Optional.empty();
        }

        @Override
        public Optional<ReadySetRef> findReadyById(UUID id, Instant now) {
            return Optional.empty();
        }

        @Override
        public StoredPage readPage(ReadySetRef set, OfferFilter filter, Direction direction,
                Optional<SortPosition> from, int limit) {
            return new StoredPage(Collections.emptyList(), false);
        }

        @Override
        public ResultSetWriter begin(SearchKey key, java.time.Instant now) {
            return new BufferingResultSetWriter(key, this::save);
        }

        @Override
        public UUID save(ResultSet set) {
            saves.incrementAndGet();
            return UUID.randomUUID();
        }
    }
}
