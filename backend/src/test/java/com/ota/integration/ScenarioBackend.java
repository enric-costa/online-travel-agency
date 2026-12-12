package com.ota.integration;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import com.ota.OtaApplication;
import com.ota.integration.MockFleet.Provider;

/**
 * The real backend application for one scenario: started on a random port with each provider base
 * URL pointing at the mock chosen by the scenario and a short provider timeout. Close it when the
 * scenario ends.
 */
public final class ScenarioBackend implements AutoCloseable {

    /** Provider timeout used by every scenario, shorter than {@link MockBehaviour#SLOW}. */
    public static final String PROVIDER_TIMEOUT = "PT1S";

    private static final Duration REQUEST_LIMIT = Duration.ofSeconds(30);

    /** What the backend answered, and how long the call took from just before sending to just after reading. */
    public record Response(int status, HttpHeaders headers, String body, Duration elapsed) { }

    private final ConfigurableApplicationContext context;
    private final HttpClient client;
    private final int port;

    private ScenarioBackend(ConfigurableApplicationContext context, int port) {
        this.context = context;
        this.port = port;
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    /** Starts the application with one mock behaviour per provider. */
    public static ScenarioBackend start(MockFleet fleet, Map<Provider, MockBehaviour> behaviours) {
        ConfigurableApplicationContext context = new SpringApplicationBuilder(OtaApplication.class)
                // Command-line args outrank application.yml; default properties would be overridden by it.
                .run(
                        "--server.port=0",
                        "--providers.alpha-base-url=" + fleet.baseUrl(Provider.ALPHA, behaviours.get(Provider.ALPHA)),
                        "--providers.beta-base-url=" + fleet.baseUrl(Provider.BETA, behaviours.get(Provider.BETA)),
                        "--providers.gamma-base-url=" + fleet.baseUrl(Provider.GAMMA, behaviours.get(Provider.GAMMA)),
                        "--search.provider-timeout=" + PROVIDER_TIMEOUT);
        int port = context.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
        return new ScenarioBackend(context, port);
    }

    /** Sends {@code GET /api/itineraries?<query>} and measures the call. */
    public Response get(String query) {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/itineraries?" + query))
                .timeout(REQUEST_LIMIT)
                .GET()
                .build();
        long start = System.nanoTime();
        try {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
            return new Response(response.statusCode(), response.headers(), response.body(), elapsed);
        } catch (IOException e) {
            throw new IllegalStateException("request to the scenario backend failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while calling the scenario backend", e);
        }
    }

    @Override
    public void close() {
        context.close();
    }
}
