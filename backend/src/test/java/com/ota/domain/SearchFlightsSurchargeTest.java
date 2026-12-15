package com.ota.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Example tests for the fuel surcharge inside {@link SearchFlights}, with Fake_Providers and a Fake_Directory.
 *
 * <p><b>Validates: Requirements 5.3, 5.5, 5.6, 9.7</b>
 */
class SearchFlightsSurchargeTest {

    private static final FlightSearch SEARCH = new FlightSearch("LIS", "FCO", LocalDate.of(2030, 1, 15));
    private static final Markup MARKUP = new Markup(new BigDecimal("5"));
    private static final BigDecimal AMOUNT = new BigDecimal("45.00");
    private static final Map<String, String> COUNTRIES =
            Map.of("LIS", "PT", "MAD", "ES", "FCO", "IT", "CDG", "FR");
    private static final AirportDirectory FAKE_DIRECTORY = code -> Optional.ofNullable(COUNTRIES.get(code));

    private ExecutorService executor;

    @BeforeEach
    void setUp() {
        executor = Executors.newVirtualThreadPerTaskExecutor();
    }

    @AfterEach
    void tearDown() {
        executor.close();
    }

    @Test
    @DisplayName("a blocked origin adds 45.00 after the markup: 100.00 at 5% gives 150.00")
    void blockedOriginIsSurcharged() {
        AggregatedResult result = search(Set.of("PT"), providers(
                offer(ProviderId.ALPHA, "A1", "100.00", "LIS", "FCO")));

        assertThat(result.itineraries()).hasSize(1);
        PricedItinerary itinerary = result.itineraries().get(0);
        assertThat(itinerary.surcharge().amount()).isEqualByComparingTo("45.00");
        assertThat(itinerary.basePrice().amount()).isEqualByComparingTo("100.00");
        assertThat(itinerary.finalPrice().amount().toPlainString()).isEqualTo("150.00");
    }

    @Test
    @DisplayName("an origin that is not blocked is priced as markup only")
    void unblockedOriginIsNotSurcharged() {
        AggregatedResult result = search(Set.of("ES"), providers(
                offer(ProviderId.ALPHA, "A1", "100.00", "LIS", "FCO")));

        assertThat(result.itineraries().get(0).surcharge().amount()).isEqualByComparingTo("0.00");
        assertThat(result.itineraries().get(0).finalPrice().amount().toPlainString()).isEqualTo("105.00");
    }

    @Test
    @DisplayName("a blocked connection with an unblocked origin and destination is not surcharged")
    void blockedConnectionOnlyIsNotSurcharged() {
        // LIS (PT) -> MAD (ES) -> FCO (IT), with only ES blocked.
        ProviderOffer viaMadrid = new ProviderOffer(ProviderId.ALPHA, "A1", List.of(
                segment("IB100", "LIS", "MAD", "2030-01-15T08:00:00Z", "2030-01-15T09:30:00Z"),
                segment("IB200", "MAD", "FCO", "2030-01-15T11:00:00Z", "2030-01-15T13:30:00Z")),
                new Money(new BigDecimal("100.00"), "EUR"));

        AggregatedResult result = search(Set.of("ES"), providers(viaMadrid));

        assertThat(result.itineraries()).hasSize(1);
        assertThat(result.itineraries().get(0).surcharge().amount()).isEqualByComparingTo("0.00");
        assertThat(result.itineraries().get(0).finalPrice().amount().toPlainString()).isEqualTo("105.00");
    }

    @Test
    @DisplayName("the same itinerary from two providers is priced once, from the cheaper offer")
    void sharedItineraryIsPricedOnce() {
        AggregatedResult result = search(Set.of("PT"), List.of(
                FakeFlightProvider.returning(ProviderId.ALPHA,
                        List.of(offer(ProviderId.ALPHA, "A1", "100.00", "LIS", "FCO"))),
                FakeFlightProvider.returning(ProviderId.BETA,
                        List.of(offer(ProviderId.BETA, "B1", "120.00", "LIS", "FCO"))),
                FakeFlightProvider.returning(ProviderId.GAMMA, List.of())));

        assertThat(result.itineraries()).hasSize(1);
        PricedItinerary itinerary = result.itineraries().get(0);
        assertThat(itinerary.offer().offerId()).isEqualTo("A1");
        assertThat(itinerary.surcharge().amount()).isEqualByComparingTo("45.00");
        assertThat(itinerary.finalPrice().amount().toPlainString()).isEqualTo("150.00");
    }

    @Test
    @DisplayName("provider outcomes are the same with an empty and a blocked list")
    void outcomesAreUnchanged() {
        List<FlightProvider> empty = providers(offer(ProviderId.ALPHA, "A1", "100.00", "LIS", "FCO"));
        List<FlightProvider> blocked = providers(offer(ProviderId.ALPHA, "A1", "100.00", "LIS", "FCO"));

        AggregatedResult without = search(Set.of(), empty);
        AggregatedResult with = search(Set.of("PT"), blocked);

        assertThat(statuses(with)).isEqualTo(statuses(without));
        assertThat(statuses(with)).containsExactly(
                ProviderId.ALPHA + ":SUCCESS", ProviderId.BETA + ":SUCCESS", ProviderId.GAMMA + ":SUCCESS");
        assertThat(with.itineraries().get(0).finalPrice().amount().subtract(
                without.itineraries().get(0).finalPrice().amount())).isEqualByComparingTo("45.00");
    }

    private static List<String> statuses(AggregatedResult result) {
        return result.outcomes().stream().map(o -> o.provider() + ":" + o.status()).toList();
    }

    private static List<FlightProvider> providers(ProviderOffer alphaOffer) {
        return List.of(
                FakeFlightProvider.returning(ProviderId.ALPHA, List.of(alphaOffer)),
                FakeFlightProvider.returning(ProviderId.BETA, List.of()),
                FakeFlightProvider.returning(ProviderId.GAMMA, List.of()));
    }

    private AggregatedResult search(Set<String> blocked, List<FlightProvider> providers) {
        FuelSurchargePolicy policy = new FuelSurchargePolicy(FAKE_DIRECTORY, blocked::contains, AMOUNT);
        return new SearchFlights(providers, executor, Duration.ofSeconds(2), TestPolicies.markup(MARKUP),
                TestValidators.acceptAll(), policy).search(SEARCH);
    }

    private static ProviderOffer offer(ProviderId provider, String id, String price, String origin, String destination) {
        return new ProviderOffer(provider, id, List.of(
                segment("IB100", origin, destination, "2030-01-15T08:00:00Z", "2030-01-15T10:00:00Z")),
                new Money(new BigDecimal(price), "EUR"));
    }

    private static FlightSegment segment(String flight, String origin, String destination, String dep, String arr) {
        return new FlightSegment("IB", "Iberia", flight, origin, destination, Instant.parse(dep), Instant.parse(arr));
    }
}
