package com.ota.infrastructure.provider;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.FlightProvider;
import com.ota.domain.FlightSearch;
import com.ota.domain.ProviderId;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Wiring of the three provider adapters: beans, property overrides and startup validation of the
 * base URLs (requirements 9.1 to 9.3).
 */
@SpringBootTest
class ProvidersWiringTest {

    private static final String EMPTY_JSON = "[]";
    private static final String EMPTY_XML =
            "<?xml version=\"1.0\"?><FlightSearchResponse><Results/></FlightSearchResponse>";
    private static final String EMPTY_CSV = "ref,total,ccy,segments\n";

    private static final Stub ALPHA = Stub.start(EMPTY_JSON);
    private static final Stub BETA = Stub.start(EMPTY_XML);
    private static final Stub GAMMA = Stub.start(EMPTY_CSV);

    @DynamicPropertySource
    static void providerUrls(DynamicPropertyRegistry registry) {
        registry.add("providers.alpha-base-url", ALPHA::url);
        registry.add("providers.beta-base-url", BETA::url);
        registry.add("providers.gamma-base-url", GAMMA::url);
    }

    @AfterAll
    static void stopStubs() {
        ALPHA.stop();
        BETA.stop();
        GAMMA.stop();
    }

    @Autowired
    private List<FlightProvider> providers;

    @Test
    void exposesOneProviderPerId() {
        assertThat(providers).extracting(FlightProvider::id)
                .containsExactlyInAnyOrder(ProviderId.ALPHA, ProviderId.BETA, ProviderId.GAMMA);
    }

    @Test
    void eachBaseUrlOverrideReachesItsOwnAdapter() {
        Map<ProviderId, FlightProvider> byId = providers.stream()
                .collect(Collectors.toMap(FlightProvider::id, Function.identity()));
        FlightSearch search = new FlightSearch("BCN", "MAD", LocalDate.of(2026, 1, 3));

        assertThat(byId.get(ProviderId.ALPHA).search(search)).isEmpty();
        assertThat(ALPHA.requests()).hasSize(1);
        assertThat(BETA.requests()).isEmpty();
        assertThat(GAMMA.requests()).isEmpty();

        assertThat(byId.get(ProviderId.BETA).search(search)).isEmpty();
        assertThat(ALPHA.requests()).hasSize(1);
        assertThat(BETA.requests()).hasSize(1);
        assertThat(GAMMA.requests()).isEmpty();

        assertThat(byId.get(ProviderId.GAMMA).search(search)).isEmpty();
        assertThat(ALPHA.requests()).hasSize(1);
        assertThat(BETA.requests()).hasSize(1);
        assertThat(GAMMA.requests()).hasSize(1);

        assertThat(ALPHA.requests().getFirst())
                .isEqualTo("/itineraries?origin=BCN&destination=MAD&date=2026-01-03");
    }

    @Test
    void startupFailsNamingTheSettingWhenAUrlIsMissing() {
        runner().withPropertyValues(
                        "providers.beta-base-url=http://localhost:1",
                        "providers.gamma-base-url=http://localhost:1")
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .rootCause().hasMessageContaining("providers.alpha-base-url"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"localhost:8081", "/itineraries", "ftp://localhost:21", "file:///tmp/x"})
    void startupFailsNamingTheSettingWhenAUrlIsRelativeOrNotHttp(String badUrl) {
        for (String setting : List.of("alpha", "beta", "gamma")) {
            List<String> values = List.of("alpha", "beta", "gamma").stream()
                    .map(name -> "providers.%s-base-url=%s"
                            .formatted(name, name.equals(setting) ? badUrl : "http://localhost:1"))
                    .toList();
            runner().withPropertyValues(values.toArray(String[]::new))
                    .run(context -> assertThat(context).hasFailed().getFailure()
                            .rootCause()
                            .hasMessageContaining("providers." + setting + "-base-url")
                            .hasMessageContaining(badUrl));
        }
    }

    private static ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withUserConfiguration(ProvidersConfiguration.class);
    }

    /** JDK HTTP server returning a fixed body and recording each request target. */
    private static final class Stub {
        private final HttpServer server;
        private final List<String> requests = new CopyOnWriteArrayList<>();

        private Stub(HttpServer server) {
            this.server = server;
        }

        static Stub start(String body) {
            try {
                HttpServer server = HttpServer.create(
                        new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
                Stub stub = new Stub(server);
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                server.createContext("/", exchange -> {
                    stub.requests.add(exchange.getRequestURI().toString());
                    exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=UTF-8");
                    exchange.sendResponseHeaders(200, bytes.length);
                    exchange.getResponseBody().write(bytes);
                    exchange.close();
                });
                server.start();
                return stub;
            } catch (IOException e) {
                throw new IllegalStateException("Cannot start stub server", e);
            }
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        List<String> requests() {
            return requests;
        }

        void stop() {
            server.stop(0);
        }
    }
}
