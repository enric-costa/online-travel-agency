package com.ota.infrastructure.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ota.domain.FlightSearch;
import com.ota.domain.ProviderCommunicationException;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ProviderParsingException;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Examples for the streaming read of spec 016: offers reach the consumer while the body is still being read,
 * bad bodies fail as parsing failures, HTTP and connection failures as communication failures, and a cancelled
 * call closes the response.
 */
class StreamingProviderExamplesTest {

    private static final FlightSearch SEARCH = new FlightSearch("BCN", "LHR", LocalDate.of(2026, 1, 3));

    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private static ProviderPayloadParser parserFor(ProviderId id) {
        return switch (id) {
            case ALPHA -> new AlphaJsonParser();
            case BETA -> new BetaXmlParser();
            case GAMMA -> new GammaCsvParser();
        };
    }

    private static String write(ProviderId id, List<ProviderOffer> offers) {
        return switch (id) {
            case ALPHA -> AlphaJsonTestWriter.write(offers);
            case BETA -> BetaXmlTestWriter.write(offers);
            case GAMMA -> GammaCsvTestWriter.write(offers);
        };
    }

    private HttpFlightProvider providerAt(ProviderId id, int port) {
        return new HttpFlightProvider(parserFor(id),
                ProvidersConfiguration.api("http://localhost:" + port, Duration.ofSeconds(5)));
    }

    private void respond(int status, byte[] body) {
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
            if (body.length > 0) {
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.start();
    }

    /** <b>Validates: Requirements 4.1</b> */
    @ParameterizedTest
    @EnumSource(ProviderId.class)
    void theFirstOfferReachesTheConsumerBeforeTheReaderIsExhausted(ProviderId id) {
        String payload = write(id, new OfferGenerator(7).offers(id, 300, 300));
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        int[] consumed = {0};
        InputStream counting = new ByteArrayInputStream(bytes) {
            @Override
            public synchronized int read(byte[] b, int off, int len) {
                int n = super.read(b, off, len);
                if (n > 0) {
                    consumed[0] += n;
                }
                return n;
            }

            @Override
            public synchronized int read() {
                int b = super.read();
                if (b >= 0) {
                    consumed[0]++;
                }
                return b;
            }
        };
        List<Integer> consumedAtOffer = new ArrayList<>();

        parserFor(id).parse(counting, offer -> consumedAtOffer.add(consumed[0]));

        assertThat(consumedAtOffer).hasSize(300);
        assertThat(consumedAtOffer.getFirst()).isLessThan(bytes.length / 2);
        assertThat(consumed[0]).isEqualTo(bytes.length);
    }

    /** <b>Validates: Requirements 4.4</b> */
    @ParameterizedTest
    @EnumSource(ProviderId.class)
    void anEmptyBodyFailsAsAParsingFailure(ProviderId id) {
        assertThatThrownBy(() -> parserFor(id).parse(new ByteArrayInputStream(new byte[0]), offer -> { }))
                .isInstanceOf(ProviderParsingException.class);
    }

    /** <b>Validates: Requirements 4.4</b> */
    @ParameterizedTest
    @EnumSource(ProviderId.class)
    void aTruncatedBodyFailsAsAParsingFailure(ProviderId id) {
        String payload = write(id, new OfferGenerator(11).offers(id, 5, 5));
        byte[] truncated = payload.substring(0, payload.length() - 12).getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> parserFor(id).parse(new ByteArrayInputStream(truncated), offer -> { }))
                .isInstanceOf(ProviderParsingException.class);
    }

    /** <b>Validates: Requirements 4.4, 4.5</b> */
    @ParameterizedTest
    @EnumSource(ProviderId.class)
    void anEmptyHttpBodyFailsAsAParsingFailure(ProviderId id) {
        respond(200, new byte[0]);
        HttpFlightProvider provider = providerAt(id, server.getAddress().getPort());
        assertThatThrownBy(() -> provider.stream(SEARCH, offer -> { }))
                .isInstanceOf(ProviderParsingException.class);
    }

    /** <b>Validates: Requirements 4.5</b> */
    @ParameterizedTest
    @EnumSource(ProviderId.class)
    void aTruncatedHttpBodyFailsAsAParsingFailure(ProviderId id) {
        String payload = write(id, new OfferGenerator(11).offers(id, 5, 5));
        respond(200, payload.substring(0, payload.length() - 12).getBytes(StandardCharsets.UTF_8));
        HttpFlightProvider provider = providerAt(id, server.getAddress().getPort());

        assertThatThrownBy(() -> provider.stream(SEARCH, offer -> { }))
                .isInstanceOf(ProviderParsingException.class);
    }

    /** <b>Validates: Requirements 4.5</b> */
    @ParameterizedTest
    @EnumSource(ProviderId.class)
    void httpErrorStatusesGiveACommunicationFailureWithTheStatus(ProviderId id) {
        respond(503, "unavailable".getBytes(StandardCharsets.UTF_8));
        HttpFlightProvider provider = providerAt(id, server.getAddress().getPort());

        assertThatThrownBy(() -> provider.stream(SEARCH, offer -> { }))
                .isInstanceOfSatisfying(ProviderCommunicationException.class, e -> {
                    assertThat(e.provider()).isEqualTo(id);
                    assertThat(e.httpStatus()).hasValue(503);
                });
    }

    /** <b>Validates: Requirements 4.5</b> */
    @ParameterizedTest
    @EnumSource(ProviderId.class)
    void aRefusedConnectionGivesACommunicationFailureWithoutStatus(ProviderId id) throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
            closedPort = socket.getLocalPort();
        }
        HttpFlightProvider provider = providerAt(id, closedPort);

        assertThatThrownBy(() -> provider.stream(SEARCH, offer -> { }))
                .isInstanceOfSatisfying(ProviderCommunicationException.class, e -> {
                    assertThat(e.provider()).isEqualTo(id);
                    assertThat(e.httpStatus()).isEmpty();
                });
    }

    /** <b>Validates: Requirements 4.6</b> */
    @org.junit.jupiter.api.Test
    void aCancelledCallClosesTheResponse() throws Exception {
        List<ProviderOffer> one = new OfferGenerator(3).offers(ProviderId.ALPHA, 1, 1);
        String single = AlphaJsonTestWriter.write(one);
        byte[] opening = single.substring(0, single.length() - 1).getBytes(StandardCharsets.UTF_8);
        byte[] next = ("," + single.substring(1, single.length() - 1)).getBytes(StandardCharsets.UTF_8);
        CountDownLatch serverSawClose = new CountDownLatch(1);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try {
                exchange.getResponseBody().write(opening);
                // The array never ends: only the client closing the connection stops this loop.
                while (true) {
                    exchange.getResponseBody().write(next);
                    exchange.getResponseBody().flush();
                    Thread.sleep(1);
                }
            } catch (IOException e) {
                serverSawClose.countDown();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();
        HttpFlightProvider provider = providerAt(ProviderId.ALPHA, server.getAddress().getPort());
        CountDownLatch firstOffer = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();

        Thread caller = Thread.ofVirtual().start(() -> {
            try {
                provider.stream(SEARCH, offer -> {
                    firstOffer.countDown();
                    try {
                        Thread.sleep(Duration.ofSeconds(30));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("cancelled", e);
                    }
                });
            } catch (Throwable t) {
                failure.set(t);
            }
        });
        assertThat(firstOffer.await(5, TimeUnit.SECONDS)).isTrue();

        caller.interrupt();
        caller.join(Duration.ofSeconds(5));

        assertThat(failure.get()).isNotNull();
        assertThat(serverSawClose.await(5, TimeUnit.SECONDS))
                .as("the server observed the connection being closed").isTrue();
    }
}
