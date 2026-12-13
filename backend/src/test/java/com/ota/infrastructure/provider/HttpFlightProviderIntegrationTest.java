package com.ota.infrastructure.provider;

import java.time.Duration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ota.domain.FlightSearch;
import com.ota.domain.ProviderCommunicationException;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ProviderParsingException;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Exercises {@link HttpFlightProvider} through the real {@link org.springframework.web.client.RestClient}
 * against a JDK HTTP server stub, once per provider.
 */
class HttpFlightProviderIntegrationTest {

    private static final FlightSearch SEARCH = new FlightSearch("bcn", "LHR", LocalDate.of(2026, 1, 3));

    private HttpServer server;
    private final AtomicInteger requests = new AtomicInteger();
    private final List<String> rawRequestUris = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    private volatile String body = "";
    private volatile String contentType = "text/plain";

    @BeforeEach
    void startStub() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            rawRequestUris.add(exchange.getRequestMethod() + " " + exchange.getRequestURI());
            exchange.getResponseHeaders().set("Content-Type", contentType);
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            if (bytes.length == 0) {
                exchange.sendResponseHeaders(status, -1);
            } else {
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopStub() {
        server.stop(0);
    }

    private static HttpFlightProvider providerFor(ProviderId id, String baseUrl) {
        return new HttpFlightProvider(parserFor(id), ProvidersConfiguration.api(baseUrl, Duration.ofSeconds(5)));
    }

    private static ProviderPayloadParser parserFor(ProviderId id) {
        return switch (id) {
            case ALPHA -> new AlphaJsonParser();
            case BETA -> new BetaXmlParser();
            case GAMMA -> new GammaCsvParser();
        };
    }

    private static String contentTypeFor(ProviderId id) {
        return switch (id) {
            // No charset on purpose: the mocks send none, and the client must still decode as UTF-8.
            case ALPHA -> "application/json";
            case BETA -> "application/xml";
            case GAMMA -> "text/csv";
        };
    }

    private static String write(ProviderId id, List<ProviderOffer> offers) {
        return switch (id) {
            case ALPHA -> AlphaJsonTestWriter.write(offers);
            case BETA -> BetaXmlTestWriter.write(offers);
            case GAMMA -> GammaCsvTestWriter.write(offers);
        };
    }

    private HttpFlightProvider provider(ProviderId id) {
        contentType = contentTypeFor(id);
        return providerFor(id, "http://localhost:" + server.getAddress().getPort());
    }

    /** <b>Validates: Requirements 3.1, 4.1, 5.1</b> */
    @ParameterizedTest
    @EnumSource(ProviderId.class)
    void requestsTheItinerariesPathWithUpperCaseCodesAndIsoDate(ProviderId id) {
        body = write(id, List.of());

        provider(id).search(SEARCH);

        assertThat(rawRequestUris).containsExactly("GET /itineraries?origin=BCN&destination=LHR&date=2026-01-03");
    }

    /** <b>Validates: Requirements 3.6, 4.8, 5.8</b> */
    @ParameterizedTest
    @EnumSource(ProviderId.class)
    void returnsTheOffersOfASuccessfulPayload(ProviderId id) {
        List<ProviderOffer> offers = new OfferGenerator(42).offers(id, 2, 4);
        body = write(id, offers);

        List<ProviderOffer> result = provider(id).search(SEARCH);

        assertThat(result).isEqualTo(offers);
        assertThat(requests).hasValue(1);
    }

    /** <b>Validates: Requirements 3.6, 4.8, 5.8</b> */
    @ParameterizedTest
    @EnumSource(ProviderId.class)
    void returnsAnEmptyListForAnEmptyPayload(ProviderId id) {
        body = write(id, List.of());

        assertThat(provider(id).search(SEARCH)).isEmpty();
    }

    /** <b>Validates: Requirements 8.1, 8.3, 8.4</b> */
    @ParameterizedTest
    @EnumSource(ProviderId.class)
    void mapsHttpErrorStatusesToCommunicationExceptionsWithoutRetrying(ProviderId id) {
        for (int errorStatus : new int[] {404, 500}) {
            requests.set(0);
            status = errorStatus;
            body = "error";

            assertThatThrownBy(() -> provider(id).search(SEARCH))
                    .isInstanceOfSatisfying(ProviderCommunicationException.class, e -> {
                        assertThat(e.provider()).isEqualTo(id);
                        assertThat(e.httpStatus()).hasValue(errorStatus);
                        assertThat(e).hasCauseInstanceOf(org.springframework.web.client.RestClientResponseException.class);
                    });
            assertThat(requests).as("requests for status %d", errorStatus).hasValue(1);
        }
    }

    /** <b>Validates: Requirements 8.2, 8.3</b> */
    @ParameterizedTest
    @EnumSource(ProviderId.class)
    void mapsAClosedPortToACommunicationExceptionWithACause(ProviderId id) throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
            closedPort = socket.getLocalPort();
        }
        HttpFlightProvider provider = providerFor(id, "http://localhost:" + closedPort);

        assertThatThrownBy(() -> provider.search(SEARCH))
                .isInstanceOfSatisfying(ProviderCommunicationException.class, e -> {
                    assertThat(e.provider()).isEqualTo(id);
                    assertThat(e.httpStatus()).isEmpty();
                    assertThat(e.getCause()).isNotNull();
                });
        assertThat(requests).hasValue(0);
    }

    /** <b>Validates: Requirements 3.6, 4.8, 5.8, 8.4</b> */
    @ParameterizedTest
    @EnumSource(ProviderId.class)
    void anEmptyBodyIsAParsingFailureNotAnEmptyResult(ProviderId id) {
        body = "";

        assertThatThrownBy(() -> provider(id).search(SEARCH))
                .isInstanceOfSatisfying(ProviderParsingException.class,
                        e -> assertThat(e.provider()).isEqualTo(id));
        assertThat(requests).hasValue(1);
    }

    /** <b>Validates: Requirements 11.3</b> */
    @ParameterizedTest
    @EnumSource(ProviderId.class)
    void everySearchIssuesExactlyOneRequest(ProviderId id) {
        body = write(id, List.of());
        HttpFlightProvider provider = provider(id);

        provider.search(SEARCH);
        assertThat(requests).hasValue(1);
        provider.search(SEARCH);
        assertThat(requests).hasValue(2);
    }
}
