package com.ota.infrastructure.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.ota.domain.AggregatedResult;
import com.ota.domain.FlightProvider;
import com.ota.domain.FlightSearch;
import com.ota.domain.FlightSearcher;
import com.ota.domain.ItineraryKey;
import com.ota.domain.ItineraryValidator;
import com.ota.domain.LayoverPolicy;
import com.ota.domain.Markup;
import com.ota.domain.Money;
import com.ota.domain.PricedItinerary;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ProviderOutcome;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * End-to-end test of spec 012: the real application context with the result store enabled, a real Postgres
 * (Testcontainers) and the real mock fleet (three {@code ota-mock} processes started from
 * {@code mock/target}). Each mock sits behind a counting proxy so provider calls can be counted and a
 * provider can be made to fail. A mutable clock replaces the system clock to cross the TTLs.
 *
 * <p>Skipped through a JUnit assumption when the mock jar has not been built ({@code mvn package} in
 * {@code mock/}).
 *
 * <b>Validates: Requirements 3.1, 3.2, 3.6, 4.2, 4.3, 5.1, 5.3, 6.3, 11.5, 11.6, 11.7</b>
 */
@Testcontainers
@SpringBootTest(properties = {
        "result-store.enabled=true",
        "result-store.complete-ttl=PT5M",
        "result-store.partial-ttl=PT30S",
        "result-store.response-bound=25",
        "result-store.cleanup-interval=PT1H",
        "pricing.markup-percent=5"})
class CachedSearchEndToEndTest {

    private static final String MOCK_DATE = "2026-12-12";
    /**
     * A route on which the seed 42 catalogue puts an invalid itinerary (a second leg that departs
     * before the first arrives). The catalogue holds only six invalid itineraries per day, so most
     * routes, MAD to AMS among them, have none.
     */
    private static final FlightSearch SEARCH = new FlightSearch("MAD", "FCO", LocalDate.parse(MOCK_DATE));
    private static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");
    private static final int BOUND = 25;
    private static final Path MOCK_JAR = Path.of("..", "mock", "target", "ota-mock-0.0.1-SNAPSHOT.jar");
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static final List<Process> MOCKS = new ArrayList<>();
    private static final List<CountingProxy> PROXIES = new ArrayList<>();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("result-store.database.url", POSTGRES::getJdbcUrl);
        registry.add("result-store.database.username", POSTGRES::getUsername);
        registry.add("result-store.database.password", POSTGRES::getPassword);
        registry.add("providers.alpha-base-url", () -> PROXIES.get(0).baseUrl());
        registry.add("providers.beta-base-url", () -> PROXIES.get(1).baseUrl());
        registry.add("providers.gamma-base-url", () -> PROXIES.get(2).baseUrl());
    }

    @TestConfiguration
    static class ClockConfiguration {
        /** Primary over the plain Clock of ResultStoreConfiguration. */
        @Bean
        @Primary
        MutableClock testClock() {
            return CLOCK;
        }
    }

    static final MutableClock CLOCK = new MutableClock(T0);

    @Autowired
    FlightSearcher searcher;
    @Autowired
    List<FlightProvider> providers;
    @Autowired
    DataSource dataSource;

    private JdbcClient jdbc;

    @BeforeAll
    static void startMockFleet() throws Exception {
        assumeTrue(Files.isRegularFile(MOCK_JAR), "mock jar not built, run mvn package in mock/");
        // One seed for the whole fleet, so the providers offer the same itineraries and the search must deduplicate.
        String[][] fleet = {{"ALPHA", "JSON", "42"}, {"BETA", "XML", "42"}, {"GAMMA", "CSV", "42"}};
        for (String[] mock : fleet) {
            int port = freePort();
            ProcessBuilder builder = new ProcessBuilder(
                    Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Xmx256m", "-jar", MOCK_JAR.toString());
            builder.environment().putAll(Map.of(
                    "SERVER_PORT", String.valueOf(port),
                    "MOCK_PROVIDER_ID", mock[0],
                    "MOCK_FORMAT", mock[1],
                    "MOCK_SEED", mock[2],
                    "MOCK_START_DATE", MOCK_DATE,
                    "MOCK_DAYS", "1",
                    "MOCK_MIN_ITINERARIES_PER_DAY", "20000",
                    "MOCK_MAX_ITINERARIES_PER_DAY", "20000",
                    "MOCK_FAILURE_PERCENT", "0"));
            builder.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
            MOCKS.add(builder.start());
            waitUntilHealthy(port);
            PROXIES.add(new CountingProxy("http://localhost:" + port));
        }
    }

    @AfterAll
    static void stopMockFleet() {
        PROXIES.forEach(CountingProxy::stop);
        PROXIES.clear();
        MOCKS.forEach(Process::destroy);
        MOCKS.clear();
    }

    @BeforeEach
    void reset() {
        jdbc = JdbcClient.create(dataSource);
        jdbc.sql("delete from result_set").update();
        CLOCK.set(T0);
        PROXIES.forEach(CountingProxy::reset);
    }

    @Test
    void repeatWithinTtlMakesNoProviderCallAndReturnsTheSameAnswer() {
        AggregatedResult first = searcher.search(SEARCH);
        assertThat(providerCalls()).isEqualTo(3);

        CLOCK.set(T0.plus(Duration.ofMinutes(4)));
        AggregatedResult second = searcher.search(SEARCH);

        assertThat(providerCalls()).as("no new provider call").isEqualTo(3);
        assertThat(second.itineraries()).isEqualTo(first.itineraries());
        assertThat(statuses(second)).isEqualTo(statuses(first));
        assertThat(jdbc.sql("select count(*) from result_set").query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void searchAfterExpiryCallsTheProvidersAgainAndStoresANewSet() {
        searcher.search(SEARCH);
        CLOCK.set(T0.plus(Duration.ofMinutes(5)));

        searcher.search(SEARCH);

        assertThat(providerCalls()).isEqualTo(6);
        assertThat(jdbc.sql("select count(*) from result_set where status = 'ready'").query(Integer.class).single())
                .isEqualTo(2);
    }

    @Test
    void partialResultIsStoredWithTheShortTtlAndReturnsItsStatuses() {
        PROXIES.get(2).failing(true);
        AggregatedResult first = searcher.search(SEARCH);
        assertThat(statuses(first)).containsExactly(
                ProviderOutcome.Status.SUCCESS, ProviderOutcome.Status.SUCCESS, ProviderOutcome.Status.FAILED);

        var stored = jdbc.sql("select partial, created_at, expires_at from result_set").query().singleRow();
        assertThat(stored.get("partial")).isEqualTo(true);
        assertThat(Duration.between(
                        ((java.sql.Timestamp) stored.get("created_at")).toInstant(),
                        ((java.sql.Timestamp) stored.get("expires_at")).toInstant()))
                .isEqualTo(Duration.ofSeconds(30));

        CLOCK.set(T0.plusSeconds(29));
        AggregatedResult cached = searcher.search(SEARCH);
        assertThat(providerCalls()).as("served from the store").isEqualTo(3);
        assertThat(cached.outcomes()).extracting(ProviderOutcome::provider, ProviderOutcome::status)
                .containsExactlyElementsOf(first.outcomes().stream()
                        .map(o -> org.assertj.core.groups.Tuple.tuple(o.provider(), o.status())).toList());
        assertThat(cached.itineraries()).isEqualTo(first.itineraries());

        CLOCK.set(T0.plusSeconds(30));
        searcher.search(SEARCH);
        assertThat(providerCalls()).as("partial set expired after 30 seconds").isEqualTo(6);
    }

    @Test
    void resultAboveTheBoundReturnsOnlyTheFirstOffersByPriceThenId() {
        AggregatedResult first = searcher.search(SEARCH);
        AggregatedResult cached = searcher.search(SEARCH);

        List<String> expected = storedOffers().stream()
                .sorted(Comparator.comparing(StoredOffer::finalPrice).thenComparing(StoredOffer::id))
                .limit(BOUND).map(StoredOffer::id).toList();
        assertThat(storedOffers()).hasSizeGreaterThan(BOUND);
        assertThat(ids(first.itineraries())).isEqualTo(expected);
        assertThat(ids(cached.itineraries())).isEqualTo(expected);
    }

    @Test
    void storedRowsAreTheValidatedDeduplicatedPricedAggregation() {
        searcher.search(SEARCH);
        PROXIES.forEach(CountingProxy::reset);

        ItineraryValidator validator = ItineraryValidator.standard(
                new LayoverPolicy(Duration.ofMinutes(30), Duration.ofHours(12)));
        List<ProviderOffer> raw = providers.stream().flatMap(p -> p.search(SEARCH).stream()).toList();
        Set<String> validIds = raw.stream().filter(validator::isValid)
                .map(o -> ItineraryKey.of(o).asText()).collect(Collectors.toSet());
        Set<String> rejectedOnlyIds = raw.stream().filter(o -> !validator.isValid(o))
                .map(o -> ItineraryKey.of(o).asText()).collect(Collectors.toSet());
        rejectedOnlyIds.removeAll(validIds);
        assertThat(raw.stream().filter(validator::isValid).count())
                .as("the mocks return duplicates, %s valid ids", validIds.size()).isGreaterThan(validIds.size());
        assertThat(rejectedOnlyIds).as("the mocks return invalid itineraries").isNotEmpty();

        List<StoredOffer> stored = storedOffers();
        List<String> storedIds = stored.stream().map(StoredOffer::id).toList();
        assertThat(storedIds).doesNotHaveDuplicates();
        assertThat(storedIds).doesNotContainAnyElementsOf(rejectedOnlyIds);
        assertThat(Set.copyOf(storedIds)).isEqualTo(validIds);
        Markup markup = new Markup(new BigDecimal("5"));
        assertThat(stored).allSatisfy(offer -> {
            assertThat(offer.markupPercent()).isEqualByComparingTo("5");
            assertThat(offer.finalPrice()).isEqualByComparingTo(
                    markup.applyTo(new Money(offer.basePrice(), offer.currency())).amount());
        });
    }

    private int providerCalls() {
        return PROXIES.stream().mapToInt(CountingProxy::calls).sum();
    }

    private static List<ProviderOutcome.Status> statuses(AggregatedResult result) {
        return result.outcomes().stream().sorted(Comparator.comparing(ProviderOutcome::provider))
                .map(ProviderOutcome::status).toList();
    }

    private static List<String> ids(List<PricedItinerary> offers) {
        return offers.stream().map(PricedItinerary::itineraryId).toList();
    }

    private List<StoredOffer> storedOffers() {
        return jdbc.sql("select id, base_price, final_price, currency, markup_percent from offer")
                .query((rs, n) -> new StoredOffer(rs.getString("id"), rs.getBigDecimal("base_price"),
                        rs.getBigDecimal("final_price"), rs.getString("currency").trim(),
                        rs.getBigDecimal("markup_percent")))
                .list();
    }

    private record StoredOffer(String id, BigDecimal basePrice, BigDecimal finalPrice, String currency,
                               BigDecimal markupPercent) {
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    private static void waitUntilHealthy(int port) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/health")).build();
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        while (System.nanoTime() < deadline) {
            try {
                if (HTTP.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() == 200) {
                    return;
                }
            } catch (IOException e) {
                // not up yet
            }
            Thread.sleep(250);
        }
        throw new IllegalStateException("mock on port " + port + " did not become healthy");
    }

    /** Forwards every request to a mock, counts it, and can answer 500 instead. */
    private static final class CountingProxy {
        private final HttpServer server;
        private final AtomicInteger calls = new AtomicInteger();
        private volatile boolean failing;

        CountingProxy(String target) throws IOException {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.setExecutor(Executors.newCachedThreadPool());
            server.createContext("/", exchange -> {
                calls.incrementAndGet();
                try {
                    if (failing) {
                        exchange.sendResponseHeaders(500, -1);
                        return;
                    }
                    HttpResponse<byte[]> response = HTTP.send(
                            HttpRequest.newBuilder(URI.create(target + exchange.getRequestURI())).build(),
                            HttpResponse.BodyHandlers.ofByteArray());
                    response.headers().firstValue("Content-Type")
                            .ifPresent(v -> exchange.getResponseHeaders().set("Content-Type", v));
                    exchange.sendResponseHeaders(response.statusCode(), response.body().length);
                    exchange.getResponseBody().write(response.body());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    exchange.close();
                }
            });
            server.start();
        }

        String baseUrl() {
            return "http://localhost:" + server.getAddress().getPort();
        }

        int calls() {
            return calls.get();
        }

        void failing(boolean value) {
            failing = value;
        }

        void reset() {
            calls.set(0);
            failing = false;
        }

        void stop() {
            server.stop(0);
        }
    }

    /** A clock the test moves by hand. */
    static final class MutableClock extends Clock {
        private final AtomicReference<Instant> now;

        MutableClock(Instant start) {
            this.now = new AtomicReference<>(start);
        }

        void set(Instant instant) {
            now.set(instant);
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
            return now.get();
        }
    }
}
