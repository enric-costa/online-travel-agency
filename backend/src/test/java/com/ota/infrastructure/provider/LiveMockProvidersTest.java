package com.ota.infrastructure.provider;

import java.time.Duration;
import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.FlightProvider;
import com.ota.domain.FlightSearch;
import com.ota.domain.FlightSegment;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Optional check against the real mocks, enabled with {@code LIVE_MOCKS=true}. Start them first
 * with {@code docker compose up --build -d --wait}. Base URLs default to localhost:8081 to 8083
 * and can be overridden with {@code PROVIDERS_*_BASE_URL}. It guards against drift between the
 * test-only wire writers and the mock service.
 *
 * <b>Validates: Requirements 6.1, 11.5</b>
 */
@EnabledIfEnvironmentVariable(named = "LIVE_MOCKS", matches = "true")
class LiveMockProvidersTest {

    private static final FlightSearch SEARCH = new FlightSearch("LIS", "FCO", LocalDate.of(2026, 1, 1));

    private static String url(String variable, String fallback) {
        return Optional.ofNullable(System.getenv(variable)).filter(v -> !v.isBlank()).orElse(fallback);
    }

    private static FlightProvider provider(ProviderPayloadParser parser, String variable, String fallback) {
        return new HttpFlightProvider(parser, ProvidersConfiguration.api(url(variable, fallback), Duration.ofSeconds(5)));
    }

    private static Map<String, List<FlightSegment>> segmentsByItinerary(List<ProviderOffer> offers) {
        // Offer ids are <PROVIDER>-<itineraryId>, so the part after the first dash identifies the itinerary.
        return offers.stream().collect(Collectors.toMap(
                o -> o.offerId().substring(o.offerId().indexOf('-') + 1),
                ProviderOffer::segments));
    }

    @Test
    void realMocksParseAndSharedFlightsHaveEqualSegments() {
        Map<ProviderId, List<ProviderOffer>> offers = Map.of(
                ProviderId.ALPHA, provider(new AlphaJsonParser(), "PROVIDERS_ALPHA_BASE_URL", "http://localhost:8081").search(SEARCH),
                ProviderId.BETA, provider(new BetaXmlParser(), "PROVIDERS_BETA_BASE_URL", "http://localhost:8082").search(SEARCH),
                ProviderId.GAMMA, provider(new GammaCsvParser(), "PROVIDERS_GAMMA_BASE_URL", "http://localhost:8083").search(SEARCH));

        offers.forEach((id, list) -> {
            assertThat(list).as("offers of %s", id).isNotEmpty();
            assertThat(list).allSatisfy(o -> assertThat(o.provider()).isEqualTo(id));
        });

        Map<String, List<FlightSegment>> alpha = segmentsByItinerary(offers.get(ProviderId.ALPHA));
        Map<String, List<FlightSegment>> beta = segmentsByItinerary(offers.get(ProviderId.BETA));
        Map<String, List<FlightSegment>> gamma = segmentsByItinerary(offers.get(ProviderId.GAMMA));

        long compared = List.of(alpha, beta, gamma).stream()
                .flatMap(m -> m.keySet().stream()).distinct()
                .map(key -> List.of(alpha, beta, gamma).stream()
                        .filter(m -> m.containsKey(key)).map(m -> m.get(key)).toList())
                .filter(segments -> segments.size() > 1)
                .peek(segments -> assertThat(segments).as("segments of a shared itinerary").containsOnly(segments.get(0)))
                .count();
        assertThat(compared).as("itineraries offered by more than one provider").isPositive();
    }
}
