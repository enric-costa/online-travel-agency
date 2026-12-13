package com.ota.infrastructure.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 014 through the HTTP API with the real application, a real Postgres (Testcontainers) and the real mock
 * fleet behind counting proxies: the first search calls each provider once, and every later search of the same
 * route and date with other filters, and the pages that follow, are served from the stored set with no
 * provider call. Filtered pages hold only matching offers.
 *
 * <p>Skipped through a JUnit assumption when the mock jar has not been built ({@code mvn package} in
 * {@code mock/}).
 *
 * <b>Validates: Requirements 5.5, 13.6</b>
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "result-store.enabled=true",
        "result-store.complete-ttl=PT5M",
        "result-store.page-size=25",
        "result-store.cleanup-interval=PT1H",
        "pricing.markup-percent=5"})
class FilteredSearchNoProviderCallTest {

    private static final String MOCK_DATE = "2026-12-12";
    private static final String QUERY = "origin=MAD&destination=FCO&date=" + MOCK_DATE;
    private static final Path MOCK_JAR = Path.of("..", "mock", "target", "ota-mock-0.0.1-SNAPSHOT.jar");
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = JsonMapper.builder().build();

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

    @LocalServerPort
    int port;
    @Autowired
    DataSource dataSource;

    @BeforeAll
    static void startMockFleet() throws Exception {
        assumeTrue(Files.isRegularFile(MOCK_JAR), "mock jar not built, run mvn package in mock/");
        String[][] fleet = {{"ALPHA", "JSON"}, {"BETA", "XML"}, {"GAMMA", "CSV"}};
        for (String[] mock : fleet) {
            int mockPort = freePort();
            ProcessBuilder builder = new ProcessBuilder(
                    Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Xmx256m", "-jar", MOCK_JAR.toString());
            builder.environment().putAll(Map.of(
                    "SERVER_PORT", String.valueOf(mockPort),
                    "MOCK_PROVIDER_ID", mock[0],
                    "MOCK_FORMAT", mock[1],
                    "MOCK_SEED", "42",
                    "MOCK_START_DATE", MOCK_DATE,
                    "MOCK_DAYS", "1",
                    "MOCK_MIN_ITINERARIES_PER_DAY", "5000",
                    "MOCK_MAX_ITINERARIES_PER_DAY", "5000",
                    "MOCK_FAILURE_PERCENT", "0"));
            builder.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
            MOCKS.add(builder.start());
            waitUntilHealthy(mockPort);
            PROXIES.add(new CountingProxy("http://localhost:" + mockPort));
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
        JdbcClient.create(dataSource).sql("delete from result_set").update();
        PROXIES.forEach(CountingProxy::reset);
    }

    @Test
    void otherFiltersOnAStoredSetCallNoProviderAndReturnOnlyMatchingOffers() throws Exception {
        JsonNode unfiltered = get("");
        assertThat(providerCalls()).as("the first search calls each provider once").isEqualTo(3);
        List<JsonNode> offers = unfiltered.get("offers").valueStream().toList();
        assertThat(offers).isNotEmpty();
        String carrier = offers.get(0).get("segments").get(0).get("carrierCode").asString();
        String maxPrice = offers.get(offers.size() / 2).get("price").get("amount").decimalValue().toPlainString();

        JsonNode byCarrier = get("&carrier=" + carrier.toLowerCase());
        JsonNode byPrice = get("&maxPrice=" + maxPrice);
        JsonNode both = get("&maxPrice=" + maxPrice + "&carrier=" + carrier);
        JsonNode nothing = get("&maxPrice=0");

        assertThat(providerCalls()).as("no provider call for other filters on the stored set").isEqualTo(3);
        assertThat(byCarrier.get("offers").valueStream()).isNotEmpty().allSatisfy(o ->
                assertThat(o.get("segments").valueStream().map(s -> s.get("carrierCode").asString()))
                        .contains(carrier));
        assertThat(byPrice.get("offers").valueStream()).isNotEmpty().allSatisfy(o ->
                assertThat(o.get("price").get("amount").decimalValue()).isLessThanOrEqualTo(new java.math.BigDecimal(maxPrice)));
        assertThat(both.get("offers").valueStream()).isNotEmpty().allSatisfy(o -> {
            assertThat(o.get("price").get("amount").decimalValue()).isLessThanOrEqualTo(new java.math.BigDecimal(maxPrice));
            assertThat(o.get("segments").valueStream().map(s -> s.get("carrierCode").asString())).contains(carrier);
        });
        assertThat(nothing.get("offers")).isEmpty();
        assertThat(nothing.get("providers")).hasSize(3);
    }

    @Test
    void followingACursorOfAFilteredSearchCallsNoProvider() throws Exception {
        get("");
        JsonNode filtered = get("&maxPrice=100000");
        String next = filtered.get("page").get("nextCursor").asString();

        JsonNode second = get("&maxPrice=100000.00&cursor=" + next);

        assertThat(second.get("offers")).isNotEmpty();
        assertThat(providerCalls()).isEqualTo(3);
    }

    private JsonNode get(String extraQuery) throws Exception {
        URI uri = URI.create("http://localhost:" + port + "/api/itineraries?" + QUERY + extraQuery);
        HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(uri).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static int providerCalls() {
        return PROXIES.stream().mapToInt(CountingProxy::calls).sum();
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

    /** Forwards every request to a mock and counts it. */
    private static final class CountingProxy {
        private final HttpServer server;
        private final AtomicInteger calls = new AtomicInteger();

        CountingProxy(String target) throws IOException {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.setExecutor(Executors.newCachedThreadPool());
            server.createContext("/", exchange -> {
                calls.incrementAndGet();
                try {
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

        void reset() {
            calls.set(0);
        }

        void stop() {
            server.stop(0);
        }
    }
}
