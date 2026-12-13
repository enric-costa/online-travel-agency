package com.ota.integration;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.stream.LongStream;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.ota.integration.GeneratedProviderServer.Format;

/**
 * Slow test of spec 016 (requirements 5.7, 10.3, 11.2): the real Backend in a 512 MB heap completes a cold search
 * on a Miss_Path where each of the three Providers streams 1,000,000 offers, with the real Postgres of
 * Testcontainers as the Result_Store. Run with {@code mvn test -Pslow -Dtest=MemoryBoundSlowTest}, which forks
 * the test JVM with {@code -Xmx512m}, the heap of {@code presets/volume-1m.env}. The test JVM also holds the
 * three generators and the HTTP client, so the bound is stricter than the Backend alone.
 *
 * <p>The Providers are {@link GeneratedProviderServer}s, not Mocks: a Mock at 1,000,000 itineraries per day returns
 * only the itineraries of the searched route and date (about 6,000 per Provider), and the Mock gets no new
 * variable (requirement 1.3). The offers per Provider is {@code -Dslow.offers=N} (default 1,000,000), so the
 * test can be smoke-run at a smaller size.
 *
 * <p>The figures (miss time by phase, peak heap) are printed and written to {@code target/slow/memory-bound.txt}.
 */
@Tag("slow")
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "result-store.enabled=true",
        "result-store.cleanup-interval=PT1H",
        "search.provider-timeout=PT600S",
        "result-store.single-flight-wait=PT600S",
        "pricing.markup-percent=5"})
class MemoryBoundSlowTest {

    private static final long N = Long.getLong("slow.offers", 1_000_000L);
    /** Offset between the first itineraries of consecutive Providers, so the three ranges overlap. */
    private static final long SHIFT = N / 3;
    private static final long MIB = 1024L * 1024L;
    private static final String DATE = "2026-12-12";
    private static final Path REPORT = Path.of("target", "slow", "memory-bound.txt");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static final GeneratedProviderServer ALPHA =
            GeneratedProviderServer.start(Format.JSON, "ALPHA", 0, 0, N);
    private static final GeneratedProviderServer BETA =
            GeneratedProviderServer.start(Format.XML, "BETA", 1, SHIFT, N);
    private static final GeneratedProviderServer GAMMA =
            GeneratedProviderServer.start(Format.CSV, "GAMMA", 2, 2 * SHIFT, N);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("result-store.database.url", POSTGRES::getJdbcUrl);
        registry.add("result-store.database.username", POSTGRES::getUsername);
        registry.add("result-store.database.password", POSTGRES::getPassword);
        registry.add("providers.alpha-base-url", ALPHA::baseUrl);
        registry.add("providers.beta-base-url", BETA::baseUrl);
        registry.add("providers.gamma-base-url", GAMMA::baseUrl);
    }

    @LocalServerPort
    int port;
    @Autowired
    DataSource dataSource;

    @AfterAll
    static void stopProviders() {
        ALPHA.close();
        BETA.close();
        GAMMA.close();
    }

    @Test
    void aColdSearchAtOneMillionOffersPerProviderCompletesInTheMemoryBound() throws Exception {
        long maxHeapMib = Runtime.getRuntime().maxMemory() / MIB;
        assertThat(maxHeapMib).as("heap of the test JVM, from -Xmx512m of -Pslow").isLessThanOrEqualTo(512 + 16);

        List<String> missLines = new CopyOnWriteArrayList<>();
        java.util.logging.Logger missLogger = java.util.logging.Logger.getLogger("com.ota.domain.CachedFlightSearch");
        Handler capture = new Handler() {
            @Override
            public void publish(LogRecord record) {
                String message = record.getMessage();
                if (message != null && message.startsWith("Search miss")) {
                    missLines.add(message);
                }
            }

            @Override
            public void flush() { }

            @Override
            public void close() { }
        };
        missLogger.setLevel(Level.INFO);
        missLogger.addHandler(capture);

        HeapSampler heap = HeapSampler.start();
        long beginNanos = System.nanoTime();
        HttpResponse<String> first = get("origin=LHR&destination=MAD&date=" + DATE);
        Duration missTime = Duration.ofNanos(System.nanoTime() - beginNanos);
        long peakUsedMib = heap.stop() / MIB;
        missLogger.removeHandler(capture);

        assertThat(first.statusCode()).as(first.body()).isEqualTo(200);
        assertThat(ALPHA.calls() + BETA.calls() + GAMMA.calls()).as("one call per Provider").isEqualTo(3);

        JdbcClient jdbc = JdbcClient.create(dataSource);
        long expectedStored = 2 * SHIFT + N;
        assertThat(jdbc.sql("select count(*) from offer").query(Long.class).single())
                .as("the union of the three catalogues, one offer per itinerary").isEqualTo(expectedStored);
        assertThat(jdbc.sql("select count(*) from offer_staging").query(Long.class).single())
                .as("no staging row after ready").isZero();
        assertThat(jdbc.sql("select offer_count from result_set where status = 'ready'").query(Long.class).single())
                .isEqualTo(expectedStored);

        // Cheapest_Rule at volume: the stored base price of each itinerary is the lowest of the Providers that offer it.
        long expectedCents = LongStream.range(0, expectedStored).map(MemoryBoundSlowTest::cheapestCents).sum();
        long storedCents = jdbc.sql("select (sum(base_price) * 100)::bigint from offer").query(Long.class).single();
        assertThat(storedCents).as("sum of the cheapest base prices").isEqualTo(expectedCents);

        long peakPoolMib = peakHeapPoolsMib();
        String report = """
                offers per Provider: %d (stored after deduplication: %d)
                max heap of the JVM: %d MiB
                peak used heap sampled every 50 ms (includes garbage not yet collected): %d MiB
                peak of the heap memory pools (MemoryPoolMXBean): %d MiB
                miss time, client side: %d ms
                miss lines: %s
                """.formatted(N, expectedStored, maxHeapMib, peakUsedMib, peakPoolMib, missTime.toMillis(), missLines);
        System.out.println("[slow] " + report.replace("\n", "\n[slow] "));
        Files.createDirectories(REPORT.getParent());
        Files.writeString(REPORT, report);

        assertThat(missLines).as("the Backend logged the phases of the miss").hasSize(1);
        assertThat(peakPoolMib).as("heap pools never above the limit").isLessThanOrEqualTo(maxHeapMib);
    }

    private static long cheapestCents(long i) {
        long best = Long.MAX_VALUE;
        long[] firsts = {0, SHIFT, 2 * SHIFT};
        for (int provider = 0; provider < firsts.length; provider++) {
            if (i >= firsts[provider] && i < firsts[provider] + N) {
                best = Math.min(best, GeneratedProviderServer.priceCents(provider, i));
            }
        }
        return best;
    }

    private HttpResponse<String> get(String query) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/itineraries?" + query))
                .timeout(Duration.ofMinutes(15))
                .GET()
                .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static long peakHeapPoolsMib() {
        return ManagementFactory.getMemoryPoolMXBeans().stream()
                .filter(pool -> pool.getType() == MemoryType.HEAP)
                .map(MemoryPoolMXBean::getPeakUsage)
                .mapToLong(usage -> usage.getUsed())
                .sum() / MIB;
    }

    /** Samples the used heap of the JVM while a search runs and keeps the highest value. */
    private static final class HeapSampler {
        private final AtomicLong peak = new AtomicLong();
        private final AtomicBoolean running = new AtomicBoolean(true);
        private final Thread thread;

        private HeapSampler() {
            this.thread = Thread.ofPlatform().daemon().name("heap-sampler").unstarted(() -> {
                while (running.get()) {
                    Runtime runtime = Runtime.getRuntime();
                    peak.accumulateAndGet(runtime.totalMemory() - runtime.freeMemory(), Math::max);
                    try {
                        Thread.sleep(50);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            });
        }

        static HeapSampler start() {
            HeapSampler sampler = new HeapSampler();
            ManagementFactory.getMemoryPoolMXBeans().forEach(MemoryPoolMXBean::resetPeakUsage);
            sampler.thread.start();
            return sampler;
        }

        long stop() throws InterruptedException {
            running.set(false);
            thread.join();
            return peak.get();
        }
    }
}
