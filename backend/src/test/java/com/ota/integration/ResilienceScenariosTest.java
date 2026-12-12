package com.ota.integration;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.ota.integration.MockFleet.Provider;
import com.ota.integration.ScenarioBackend.Response;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Resilience scenarios: the real backend against real mock provider processes that answer at once,
 * fail with HTTP 500, or answer after the provider timeout. The whole class is skipped, with the
 * reason, when the mock jar is missing or the mocks do not become healthy.
 *
 * <p>Time is asserted only in the scenarios that are about time (a slow provider), against the
 * provider timeout plus {@link #TIMING_MARGIN}.
 *
 * <b>Validates: Requirements 1.5, 3.1, 3.2, 3.3, 3.4, 4.3, 4.4, 4.5, 4.6, 4.7, 4.8</b>
 */
class ResilienceScenariosTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration TIMING_MARGIN = Duration.ofMillis(1_000);
    private static final Duration TIME_BOUND = Duration.parse(ScenarioBackend.PROVIDER_TIMEOUT).plus(TIMING_MARGIN);

    private static MockFleet fleet;
    private static String query;

    @BeforeAll
    static void startFleet() throws Exception {
        fleet = MockFleet.start();
        query = findRouteQuery();
    }

    @AfterAll
    static void stopFleet() {
        if (fleet != null) {
            fleet.close();
        }
    }

    @Test
    void healthyBaselineAnswersOffersWithEverySuccess() {
        Response response = search(behaviours(MockBehaviour.HEALTHY, MockBehaviour.HEALTHY, MockBehaviour.HEALTHY));

        assertThat(response.status()).isEqualTo(200);
        JsonNode body = json(response);
        assertThat(statuses(body)).containsExactlyInAnyOrderEntriesOf(
                Map.of("ALPHA", "SUCCESS", "BETA", "SUCCESS", "GAMMA", "SUCCESS"));
        assertThat(body.get("offers")).isNotEmpty();
        assertSafeBody(response);
    }

    @Test
    void betaFailingAnswersOffersFromAlphaAndGammaOnly() {
        Response response = search(behaviours(MockBehaviour.HEALTHY, MockBehaviour.FAILING, MockBehaviour.HEALTHY));

        assertThat(response.status()).isEqualTo(200);
        JsonNode body = json(response);
        assertThat(statuses(body)).containsExactlyInAnyOrderEntriesOf(
                Map.of("ALPHA", "SUCCESS", "BETA", "FAILED", "GAMMA", "SUCCESS"));
        assertThat(body.get("offers")).isNotEmpty();
        assertThat(offerProviders(body)).isSubsetOf("ALPHA", "GAMMA");
        assertSafeBody(response);
    }

    @Test
    void gammaSlowAnswersOffersFromAlphaAndBetaOnlyWithinTheTimeout() {
        Response response = search(behaviours(MockBehaviour.HEALTHY, MockBehaviour.HEALTHY, MockBehaviour.SLOW));

        assertThat(response.status()).isEqualTo(200);
        JsonNode body = json(response);
        assertThat(statuses(body)).containsExactlyInAnyOrderEntriesOf(
                Map.of("ALPHA", "SUCCESS", "BETA", "SUCCESS", "GAMMA", "TIMED_OUT"));
        assertThat(body.get("offers")).isNotEmpty();
        assertThat(offerProviders(body)).isSubsetOf("ALPHA", "BETA");
        assertThat(response.elapsed()).isLessThan(TIME_BOUND);
        assertSafeBody(response);
    }

    @Test
    void allFailingAnswersUnavailableWithEveryProviderFailed() {
        Response response = search(behaviours(MockBehaviour.FAILING, MockBehaviour.FAILING, MockBehaviour.FAILING));

        assertUnavailable(response);
        assertThat(statuses(json(response))).containsExactlyInAnyOrderEntriesOf(
                Map.of("ALPHA", "FAILED", "BETA", "FAILED", "GAMMA", "FAILED"));
    }

    @Test
    void allSlowAnswersUnavailableWithEveryProviderTimedOutWithinTheTimeout() {
        Response response = search(behaviours(MockBehaviour.SLOW, MockBehaviour.SLOW, MockBehaviour.SLOW));

        assertUnavailable(response);
        assertThat(statuses(json(response))).containsExactlyInAnyOrderEntriesOf(
                Map.of("ALPHA", "TIMED_OUT", "BETA", "TIMED_OUT", "GAMMA", "TIMED_OUT"));
        assertThat(response.elapsed()).isLessThan(TIME_BOUND);
    }

    @Test
    void oneFailingAndTwoSlowAnswersUnavailableWithMixedStatuses() {
        Response response = search(behaviours(MockBehaviour.SLOW, MockBehaviour.FAILING, MockBehaviour.SLOW));

        assertUnavailable(response);
        assertThat(statuses(json(response))).containsExactlyInAnyOrderEntriesOf(
                Map.of("ALPHA", "TIMED_OUT", "BETA", "FAILED", "GAMMA", "TIMED_OUT"));
    }

    private static Response search(Map<Provider, MockBehaviour> behaviours) {
        try (ScenarioBackend backend = ScenarioBackend.start(fleet, behaviours)) {
            return backend.get(query);
        }
    }

    private static Map<Provider, MockBehaviour> behaviours(MockBehaviour alpha, MockBehaviour beta,
            MockBehaviour gamma) {
        Map<Provider, MockBehaviour> behaviours = new EnumMap<>(Provider.class);
        behaviours.put(Provider.ALPHA, alpha);
        behaviours.put(Provider.BETA, beta);
        behaviours.put(Provider.GAMMA, gamma);
        return behaviours;
    }

    private static void assertUnavailable(Response response) {
        assertThat(response.status()).isEqualTo(503);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/problem+json"));
        JsonNode body = json(response);
        assertThat(body.get("code").asText()).isEqualTo("ALL_PROVIDERS_UNAVAILABLE");
        assertThat(body.has("offers")).isFalse();
        assertSafeBody(response);
    }

    /** No response leaks a stack trace or the address of a provider. */
    private static void assertSafeBody(Response response) {
        String body = response.body();
        assertThat(body)
                .doesNotContain("Exception")
                .doesNotContain("\tat ")
                .doesNotContain("\\tat ")
                .doesNotContain("at com.ota")
                .doesNotContain("at java.")
                .doesNotContain("localhost")
                .doesNotContain("http://")
                .doesNotContain("https://");
        for (Provider provider : Provider.values()) {
            for (MockBehaviour behaviour : MockBehaviour.values()) {
                assertThat(body).doesNotContain(fleet.baseUrl(provider, behaviour));
            }
        }
    }

    private static JsonNode json(Response response) {
        return JSON.readTree(response.body());
    }

    private static Map<String, String> statuses(JsonNode body) {
        return StreamSupport.stream(body.get("providers").spliterator(), false)
                .collect(Collectors.toMap(p -> p.get("provider").asText(), p -> p.get("status").asText()));
    }

    private static Set<String> offerProviders(JsonNode body) {
        return StreamSupport.stream(body.get("offers").spliterator(), false)
                .map(offer -> offer.get("provider").asText())
                .collect(Collectors.toSet());
    }

    /**
     * Picks the route with most Alpha offers on the search date, read straight from a healthy mock,
     * so the scenarios do not depend on which airports the seed generates.
     */
    private static String findRouteQuery() throws Exception {
        String url = fleet.baseUrl(Provider.ALPHA, MockBehaviour.HEALTHY)
                + "/itineraries?date=" + MockFleet.SEARCH_DATE;
        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        List<String> routes = StreamSupport.stream(JSON.readTree(response.body()).spliterator(), false)
                .map(offer -> offer.get("legs"))
                .map(legs -> legs.get(0).get("from").asText() + ">" + legs.get(legs.size() - 1).get("to").asText())
                .toList();
        String route = routes.stream()
                .collect(Collectors.groupingBy(r -> r, Collectors.counting()))
                .entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .orElseThrow(() -> new IllegalStateException("the mock catalogue has no offers on the search date"))
                .getKey();
        String[] airports = route.split(">");
        return "origin=" + airports[0] + "&destination=" + airports[1] + "&date=" + MockFleet.SEARCH_DATE;
    }
}
