package com.ota.infrastructure.store;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.ota.domain.Direction;
import com.ota.domain.Markup;
import com.ota.domain.OfferFilter;
import com.ota.domain.PricedItinerary;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ProviderOutcome;
import com.ota.domain.ReadySetRef;
import com.ota.domain.ResultSetWriter;
import com.ota.domain.SearchKey;
import com.ota.domain.StoredOfferIntake;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

/**
 * Task 8.5 of spec 016. Two measurements on the real writer and a real Postgres, recorded in
 * {@code docs/performance/pool-and-cleanup.md} and written to {@code target/slow/pool-and-cleanup.txt}:
 *
 * <ul>
 *   <li>the cleanup of an expired 1,000,000-offer set (time, rows removed) while readers read first Pages
 *       and a filtered Page of another stored 1,000,000-offer set (p95 with the delete idle and running);</li>
 *   <li>concurrent distinct cold searches through {@code begin}, three parallel Provider intakes and
 *       {@code complete}, for several {@code result-store.database.pool-size} values.</li>
 * </ul>
 *
 * Run with {@code mvn test -Pslow -Dtest=PoolSizeAndCleanupSlowTest}. {@code -Dslow.pool.sizes=4,10,20},
 * {@code -Dslow.pool.searches=8} and {@code -Dslow.pool.offers=100000} (per Provider) change the pool test.
 *
 * <p><b>Validates: Requirements 9.3, 9.4, 9.5, 9.6</b>
 */
@Tag("slow")
@Testcontainers
class PoolSizeAndCleanupSlowTest {

    private static final Logger LOG = Logger.getLogger(PoolSizeAndCleanupSlowTest.class.getName());
    private static final Path REPORT = Path.of("target", "slow", "pool-and-cleanup.txt");

    private static final int SET_OFFERS = Integer.getInteger("slow.cleanup.offers", 1_000_000);
    private static final int PAGE = 50;
    private static final int READERS = 4;
    private static final int SEARCHES = Integer.getInteger("slow.pool.searches", 8);
    private static final int OFFERS_PER_PROVIDER = Integer.getInteger("slow.pool.offers", 100_000);
    private static final int[] POOL_SIZES = Arrays.stream(System.getProperty("slow.pool.sizes", "4,10,20,6,4,10").split(","))
            .mapToInt(Integer::parseInt).toArray();
    private static final Markup MARKUP = new Markup(new BigDecimal("10"));
    private static final Instant T0 = PostgresResultStorePlansAtOneMillionSlowTest.T0;

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @BeforeAll
    static void migrate() throws IOException {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .load()
                .migrate();
        Files.createDirectories(REPORT.getParent());
        Files.writeString(REPORT, "", StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
    }

    @Test
    void cleanupOfAnExpiredOneMillionSetRemovesAllItsRowsWhileAnotherSetIsRead() throws Exception {
        try (HikariDataSource dataSource = dataSource(10)) {
            JdbcClient jdbc = JdbcClient.create(dataSource);
            PostgresResultStore store = new PostgresResultStore(dataSource);

            // Set A expires at T0 + 1h and is cleaned; set B stays valid.
            ReadySetRef expired = fillSet(store, new SearchKey(LocalDate.of(2030, 2, 1), "MAD", "BCN"),
                    T0.plus(Duration.ofHours(1)), 1);
            ReadySetRef kept = fillSet(store, new SearchKey(LocalDate.of(2030, 2, 2), "MAD", "BCN"),
                    T0.plus(Duration.ofDays(30)), 2);
            long keptOffers = count(jdbc, "offer", kept.id().toString());
            long keptCarriers = count(jdbc, "offer_carrier", kept.id().toString());
            assertThat(count(jdbc, "offer", expired.id().toString())).isEqualTo(SET_OFFERS);
            long expiredCarriers = count(jdbc, "offer_carrier", expired.id().toString());
            assertThat(expiredCarriers).isPositive();

            // Reads of set B with the delete idle (the reference), then while the delete runs.
            Readers idle = Readers.start(store, kept);
            Thread.sleep(8_000);
            LatencySummary idleFirst = idle.stop(true);
            LatencySummary idleFiltered = idle.summary(false);

            Readers during = Readers.start(store, kept);
            Thread.sleep(1_000);
            long begin = System.nanoTime();
            int deleted = store.deleteExpired(T0.plus(Duration.ofHours(2)));
            long deleteMillis = (System.nanoTime() - begin) / 1_000_000;
            Thread.sleep(1_000);
            LatencySummary duringFirst = during.stop(true);
            LatencySummary duringFiltered = during.summary(false);

            String report = """
                    == cleanup of an expired set of %d offers (%d offer_carrier rows), pool 10, %d reader threads ==
                    delete of the expired set (deleteExpired): %d ms, sets deleted: %d
                    first Page of the other set, delete idle:    %s
                    first Page of the other set, delete running: %s
                    carrier + max price Page, delete idle:       %s
                    carrier + max price Page, delete running:    %s
                    """.formatted(SET_OFFERS, expiredCarriers, READERS, deleteMillis, deleted,
                    idleFirst, duringFirst, idleFiltered, duringFiltered);
            record(report);

            assertThat(deleted).isEqualTo(1);
            assertThat(duringFirst.count()).as("readers made progress while the delete ran").isPositive();
            assertThat(rowsOfSet(jdbc, expired.id().toString())).as("no row of the expired set remains").isZero();
            assertThat(count(jdbc, "offer", kept.id().toString())).isEqualTo(keptOffers);
            assertThat(count(jdbc, "offer_carrier", kept.id().toString())).isEqualTo(keptCarriers);
            assertThat(jdbc.sql("select count(*) from result_set where id = ?::uuid")
                    .param(kept.id().toString()).query(Long.class).single()).isEqualTo(1);
        }
    }

    @Test
    void concurrentColdSearchesForSeveralPoolSizes() throws Exception {
        StringBuilder report = new StringBuilder("""
                == %d concurrent distinct cold searches, 3 Providers x %d offers each (%d offers per search), chunk 1000 ==
                """.formatted(SEARCHES, OFFERS_PER_PROVIDER, 3L * OFFERS_PER_PROVIDER));
        for (int poolSize : POOL_SIZES) {
            try (HikariDataSource dataSource = dataSource(poolSize)) {
                JdbcClient jdbc = JdbcClient.create(dataSource);
                jdbc.sql("truncate result_set, offer, offer_carrier, offer_staging, provider_status").update();
                PostgresResultStore store = new PostgresResultStore(dataSource);
                report.append(coldSearchesWithPool(poolSize, dataSource, store, jdbc));
            }
        }
        record(report.toString());
    }

    // ---- Concurrent cold searches ----

    private static String coldSearchesWithPool(int poolSize, HikariDataSource dataSource, PostgresResultStore store,
                                               JdbcClient jdbc) throws Exception {
        // A small stored set that other users read (hits) while the cold searches write.
        ReadySetRef stored = fillSet(store, new SearchKey(LocalDate.of(2030, 6, 1), "MAD", "BCN"),
                T0.plus(Duration.ofDays(30)), 7, 30_000);
        AtomicInteger peakWaiting = new AtomicInteger();
        AtomicInteger peakActive = new AtomicInteger();
        AtomicBoolean sampling = new AtomicBoolean(true);
        Thread sampler = Thread.ofPlatform().daemon().start(() -> {
            while (sampling.get()) {
                var pool = dataSource.getHikariPoolMXBean();
                peakWaiting.accumulateAndGet(pool.getThreadsAwaitingConnection(), Math::max);
                peakActive.accumulateAndGet(pool.getActiveConnections(), Math::max);
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
        Readers hits = Readers.start(store, stored, 2);
        long begin = System.nanoTime();
        List<Long> perSearchMillis;
        try (ExecutorService searches = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Long>> futures = IntStream.range(0, SEARCHES)
                    .mapToObj(s -> searches.submit(() -> coldSearch(store, s)))
                    .toList();
            perSearchMillis = new ArrayList<>();
            for (Future<Long> future : futures) {
                try {
                    perSearchMillis.add(future.get());
                } catch (ExecutionException e) {
                    throw new AssertionError("a cold search failed with pool size " + poolSize, e.getCause());
                }
            }
        }
        long wallMillis = (System.nanoTime() - begin) / 1_000_000;
        sampling.set(false);
        sampler.join();
        LatencySummary hitLatency = hits.stop(true);

        long expected = (long) SEARCHES * 3 * OFFERS_PER_PROVIDER;
        assertThat(jdbc.sql("select count(*) from result_set where status = 'ready'").query(Long.class).single())
                .isEqualTo(SEARCHES + 1L);
        assertThat(jdbc.sql("select count(*) from offer").query(Long.class).single()).isEqualTo(expected + 30_000);
        assertThat(jdbc.sql("select count(*) from offer_staging").query(Long.class).single()).isZero();

        long[] sorted = perSearchMillis.stream().mapToLong(Long::longValue).sorted().toArray();
        String line = ("pool-size %2d: wall %7d ms for %d searches (%d offers/s), per search median %d ms, "
                + "p95 %d ms, max %d ms, peak active connections %d, peak threads waiting %d%n"
                + "              first Page reads of another stored set meanwhile: %s%n")
                .formatted(poolSize, wallMillis, SEARCHES, expected * 1000 / Math.max(wallMillis, 1),
                        sorted[sorted.length / 2], percentile(sorted, 95), sorted[sorted.length - 1],
                        peakActive.get(), peakWaiting.get(), hitLatency);
        LOG.info(line);
        return line;
    }

    /** One cold search: begin, three Providers streaming in parallel, complete, first Page. Returns millis. */
    private static long coldSearch(PostgresResultStore store, int searchIndex) throws Exception {
        long begin = System.nanoTime();
        SearchKey key = new SearchKey(LocalDate.of(2031, 1, 1).plusDays(searchIndex), "MAD", "BCN");
        ResultSetWriter writer = store.begin(key, T0);
        List<ProviderId> providers = List.of(ProviderId.values());
        try (ExecutorService streams = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = IntStream.range(0, providers.size())
                    .mapToObj(p -> streams.submit(() -> stream(writer, providers.get(p), searchIndex, p)))
                    .collect(java.util.stream.Collectors.toList());
            for (Future<?> future : futures) {
                future.get();
            }
        }
        List<ProviderOutcome> outcomes = providers.stream()
                .map(p -> new ProviderOutcome(p, ProviderOutcome.Status.SUCCESS, Duration.ofMillis(5)))
                .toList();
        ReadySetRef ready = writer.complete(outcomes, T0, T0.plus(Duration.ofHours(1)));
        store.readPage(ready, OfferFilter.NONE, Direction.FORWARD, Optional.empty(), PAGE);
        return (System.nanoTime() - begin) / 1_000_000;
    }

    private static void stream(ResultSetWriter writer, ProviderId provider, int searchIndex, int providerIndex) {
        Random random = new Random(1_000L * searchIndex + providerIndex);
        StoredOfferIntake intake = writer.open(provider);
        int first = searchIndex * 3 * OFFERS_PER_PROVIDER + providerIndex * OFFERS_PER_PROVIDER;
        for (int i = 0; i < OFFERS_PER_PROVIDER; i++) {
            ProviderOffer offer = PostgresResultStorePlansAtOneMillionSlowTest.offer(random, provider, first + i);
            intake.accept(PricedItinerary.of(offer, MARKUP));
        }
        intake.commit();
    }

    // ---- Cleanup ----

    private static ReadySetRef fillSet(PostgresResultStore store, SearchKey key, Instant expiresAt, long seed) {
        return fillSet(store, key, expiresAt, seed, SET_OFFERS);
    }

    private static ReadySetRef fillSet(PostgresResultStore store, SearchKey key, Instant expiresAt, long seed,
                                       int total) {
        Random random = new Random(seed);
        long begin = System.nanoTime();
        ResultSetWriter writer = store.begin(key, T0);
        List<ProviderId> providers = List.of(ProviderId.values());
        int next = (int) (seed * 10_000_000);
        for (int p = 0; p < providers.size(); p++) {
            int share = p == providers.size() - 1 ? total - 2 * (total / 3) : total / 3;
            StoredOfferIntake intake = writer.open(providers.get(p));
            for (int i = 0; i < share; i++, next++) {
                intake.accept(PricedItinerary.of(
                        PostgresResultStorePlansAtOneMillionSlowTest.offer(random, providers.get(p), next), MARKUP));
            }
            intake.commit();
        }
        ReadySetRef ready = writer.complete(providers.stream()
                .map(p -> new ProviderOutcome(p, ProviderOutcome.Status.SUCCESS, Duration.ofMillis(5))).toList(),
                T0, expiresAt);
        LOG.info("filled a set of %d offers in %d ms".formatted(total, (System.nanoTime() - begin) / 1_000_000));
        return ready;
    }

    private static long count(JdbcClient jdbc, String table, String setId) {
        return jdbc.sql("select count(*) from " + table + " where result_set_id = ?::uuid")
                .param(setId).query(Long.class).single();
    }

    private static long rowsOfSet(JdbcClient jdbc, String setId) {
        return jdbc.sql("""
                        select (select count(*) from result_set where id = ?::uuid)
                             + (select count(*) from offer where result_set_id = ?::uuid)
                             + (select count(*) from offer_carrier where result_set_id = ?::uuid)
                             + (select count(*) from offer_staging where result_set_id = ?::uuid)
                             + (select count(*) from provider_status where result_set_id = ?::uuid)""")
                .param(setId).param(setId).param(setId).param(setId).param(setId)
                .query(Long.class).single();
    }

    /** Reader threads reading the first Page and a carrier + max price Page of a stored set in a loop. */
    private static final class Readers {
        private final AtomicBoolean running = new AtomicBoolean(true);
        private final List<Long> first = java.util.Collections.synchronizedList(new ArrayList<>());
        private final List<Long> filtered = java.util.Collections.synchronizedList(new ArrayList<>());
        private final List<Thread> threads = new ArrayList<>();

        static Readers start(PostgresResultStore store, ReadySetRef set) {
            return start(store, set, READERS);
        }

        static Readers start(PostgresResultStore store, ReadySetRef set, int threads) {
            Readers readers = new Readers();
            OfferFilter filter = new OfferFilter(Optional.of(new BigDecimal("900.00")), java.util.Set.of("IB"));
            for (int i = 0; i < threads; i++) {
                readers.threads.add(Thread.ofPlatform().daemon().start(() -> {
                    while (readers.running.get()) {
                        readers.first.add(timed(() -> store.readPage(set, OfferFilter.NONE, Direction.FORWARD,
                                Optional.empty(), PAGE)));
                        readers.filtered.add(timed(() -> store.readPage(set, filter, Direction.FORWARD,
                                Optional.empty(), PAGE)));
                    }
                }));
            }
            return readers;
        }

        LatencySummary stop(boolean firstPage) throws InterruptedException {
            running.set(false);
            for (Thread thread : threads) {
                thread.join();
            }
            return summary(firstPage);
        }

        LatencySummary summary(boolean firstPage) {
            List<Long> source = firstPage ? first : filtered;
            long[] micros;
            synchronized (source) {
                micros = source.stream().mapToLong(Long::longValue).sorted().toArray();
            }
            return new LatencySummary(micros.length, micros.length == 0 ? 0 : percentile(micros, 50),
                    micros.length == 0 ? 0 : percentile(micros, 95), micros.length == 0 ? 0 : micros[micros.length - 1]);
        }

        private static long timed(Runnable read) {
            long begin = System.nanoTime();
            read.run();
            return (System.nanoTime() - begin) / 1_000;
        }
    }

    /** Latencies in microseconds. */
    private record LatencySummary(int count, long p50, long p95, long max) {
        @Override
        public String toString() {
            return "n=%d p50=%.2f ms p95=%.2f ms max=%.2f ms".formatted(count, p50 / 1000.0, p95 / 1000.0, max / 1000.0);
        }
    }

    private static long percentile(long[] sorted, int percentile) {
        int index = (int) Math.ceil(percentile / 100.0 * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(index, sorted.length - 1))];
    }

    private static HikariDataSource dataSource(int poolSize) {
        HikariConfig config = new HikariConfig();
        String url = POSTGRES.getJdbcUrl();
        config.setJdbcUrl(url + (url.contains("?") ? "&" : "?") + "reWriteBatchedInserts=true");
        config.setUsername(POSTGRES.getUsername());
        config.setPassword(POSTGRES.getPassword());
        config.setMaximumPoolSize(poolSize);
        config.setConnectionTimeout(Duration.ofMinutes(10).toMillis());
        return new HikariDataSource(config);
    }

    private static synchronized void record(String text) {
        System.out.println("[slow] " + text.replace("\n", "\n[slow] "));
        try {
            Files.writeString(REPORT, text + System.lineSeparator(), StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
