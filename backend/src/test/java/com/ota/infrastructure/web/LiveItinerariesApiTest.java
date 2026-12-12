package com.ota.infrastructure.web;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Calls the running backend over HTTP. It is skipped through a JUnit assumption when the backend or
 * any provider mock is unreachable. Start the stack with {@code docker compose up --build -d --wait}.
 * The backend URL defaults to localhost:8080 and can be overridden with {@code OTA_BACKEND_BASE_URL};
 * the mocks default to localhost:8081 to 8083 and follow {@code PROVIDERS_*_BASE_URL}.
 *
 * <b>Validates: Requirements 3.1, 3.2, 4.1, 4.2, 8.4, 8.5</b>
 */
class LiveItinerariesApiTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    /** First day of the mock catalogue: {@code MOCK_START_DATE}, with the docker-compose value as fallback. */
    private static final String MOCK_DATE =
            Optional.ofNullable(System.getenv("MOCK_START_DATE")).filter(v -> !v.isBlank()).orElse("2026-12-12");

    private static String url(String variable, String fallback) {
        return Optional.ofNullable(System.getenv(variable)).filter(v -> !v.isBlank()).orElse(fallback);
    }

    private static boolean reachable(String baseUrl) {
        URI uri = URI.create(baseUrl);
        int port = uri.getPort() != -1 ? uri.getPort() : "https".equals(uri.getScheme()) ? 443 : 80;
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(uri.getHost(), port), 500);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static String backendUrl() {
        String backend = url("OTA_BACKEND_BASE_URL", "http://localhost:8080");
        assumeTrue(reachable(backend)
                        && reachable(url("PROVIDERS_ALPHA_BASE_URL", "http://localhost:8081"))
                        && reachable(url("PROVIDERS_BETA_BASE_URL", "http://localhost:8082"))
                        && reachable(url("PROVIDERS_GAMMA_BASE_URL", "http://localhost:8083")),
                "backend or provider mocks are not reachable, start them with docker compose");
        return backend;
    }

    private static HttpResponse<String> get(String backend, String query) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(backend + "/api/itineraries?" + query))
                .timeout(Duration.ofSeconds(15))
                .GET()
                .build();
        return CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static Set<String> texts(JsonNode array, String field) {
        return StreamSupport.stream(array.spliterator(), false)
                .map(node -> node.get(field).asText())
                .collect(Collectors.toSet());
    }

    @Test
    void knownRouteReturnsOffersAndReportsAllThreeProviders() throws Exception {
        HttpResponse<String> response = get(backendUrl(), "origin=LIS&destination=FCO&date=" + MOCK_DATE);

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = JSON.readTree(response.body());
        // Injected failures make provider statuses vary, so only the providers are checked.
        assertThat(body.get("offers")).isNotEmpty();
        assertThat(texts(body.get("offers"), "itineraryId")).hasSameSizeAs(body.get("offers"));
        assertThat(body.get("providers")).hasSize(3);
        assertThat(texts(body.get("providers"), "provider")).containsExactlyInAnyOrder("ALPHA", "BETA", "GAMMA");
    }

    @Test
    void unknownRouteReturnsOkWithEmptyOfferList() throws Exception {
        HttpResponse<String> response = get(backendUrl(), "origin=ZZZ&destination=YYY&date=" + MOCK_DATE);

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.get("offers")).isEmpty();
        assertThat(body.get("providers")).hasSize(3);
    }
}
