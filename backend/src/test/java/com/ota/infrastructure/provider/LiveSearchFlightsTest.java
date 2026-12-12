package com.ota.infrastructure.provider;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import org.junit.jupiter.api.Test;

import com.ota.domain.AggregatedResult;
import com.ota.domain.FlightProvider;
import com.ota.domain.FlightSearch;
import com.ota.domain.Markup;
import com.ota.domain.PricedItinerary;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOutcome;
import com.ota.domain.SearchFlights;

/**
 * Runs {@link SearchFlights} through the real HTTP adapters against the three running mocks. It is
 * skipped through a JUnit assumption when any mock is unreachable. Start them with
 * {@code docker compose up --build -d --wait}. Base URLs default to localhost:8081 to 8083 and can
 * be overridden with {@code PROVIDERS_*_BASE_URL}.
 *
 * <b>Validates: Requirements 8.1, 8.2</b>
 */
class LiveSearchFlightsTest {

    private static final FlightSearch SEARCH = new FlightSearch("LIS", "FCO", LocalDate.of(2026, 1, 1));
    private static final Duration TIMEOUT = Duration.ofSeconds(6);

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

    @Test
    void searchThroughRealAdaptersReturnsOneOfferPerItineraryWithAllThreeProvidersSuccessful() {
        String alphaUrl = url("PROVIDERS_ALPHA_BASE_URL", "http://localhost:8081");
        String betaUrl = url("PROVIDERS_BETA_BASE_URL", "http://localhost:8082");
        String gammaUrl = url("PROVIDERS_GAMMA_BASE_URL", "http://localhost:8083");
        assumeTrue(reachable(alphaUrl) && reachable(betaUrl) && reachable(gammaUrl),
                "provider mocks are not reachable, start them with docker compose");

        List<FlightProvider> providers = List.of(
                new HttpFlightProvider(new AlphaJsonParser(), ProvidersConfiguration.api(alphaUrl, TIMEOUT)),
                new HttpFlightProvider(new BetaXmlParser(), ProvidersConfiguration.api(betaUrl, TIMEOUT)),
                new HttpFlightProvider(new GammaCsvParser(), ProvidersConfiguration.api(gammaUrl, TIMEOUT)));

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            AggregatedResult result = new SearchFlights(providers, executor, TIMEOUT, new Markup(new BigDecimal("5")),
                    com.ota.domain.TestValidators.acceptAll()).search(SEARCH);

            assertThat(result.outcomes())
                    .extracting(ProviderOutcome::provider, ProviderOutcome::status)
                    .containsExactly(
                            org.assertj.core.groups.Tuple.tuple(ProviderId.ALPHA, ProviderOutcome.Status.SUCCESS),
                            org.assertj.core.groups.Tuple.tuple(ProviderId.BETA, ProviderOutcome.Status.SUCCESS),
                            org.assertj.core.groups.Tuple.tuple(ProviderId.GAMMA, ProviderOutcome.Status.SUCCESS));
            // The compose catalogue has one itinerary on the Known_Route, sold by all three providers.
            // It comes back once, at the cheapest provider price plus the 5% markup.
            assertThat(result.itineraries()).hasSize(1);
            PricedItinerary itinerary = result.itineraries().get(0);
            assertThat(itinerary.finalPrice().amount())
                    .isEqualByComparingTo(itinerary.basePrice().amount().multiply(new BigDecimal("1.05"))
                            .setScale(2, RoundingMode.HALF_UP));
        }
    }
}
