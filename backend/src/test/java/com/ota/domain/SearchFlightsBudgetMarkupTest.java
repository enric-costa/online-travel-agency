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
 * Example tests for the budget carrier markup inside {@link SearchFlights}, with Fake_Providers and a
 * Fake_Directory of carriers.
 *
 * <p><b>Validates: Requirements 5.3, 5.5, 9.6</b>
 */
class SearchFlightsBudgetMarkupTest {

    private static final FlightSearch SEARCH = new FlightSearch("LIS", "FCO", LocalDate.of(2030, 1, 15));
    private static final Map<String, CarrierType> TYPES =
            Map.of("IB", CarrierType.FULL_SERVICE, "FR", CarrierType.BUDGET);
    private static final CarrierDirectory FAKE_CARRIERS = code -> Optional.ofNullable(TYPES.get(code));
    private static final AirportDirectory FAKE_AIRPORTS =
            code -> Optional.of("LIS".equals(code) ? "PT" : "IT");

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
    @DisplayName("a budget-only itinerary is priced at 12%: 100.00 gives 112.00")
    void budgetOnly() {
        PricedItinerary itinerary = single(search(Set.of(), alpha(offer(ProviderId.ALPHA, "A1", "100.00", "FR"))));
        assertThat(itinerary.finalPrice().amount().toPlainString()).isEqualTo("112.00");
        assertThat(itinerary.markupPercent()).isEqualByComparingTo("12");
    }

    @Test
    @DisplayName("a mixed itinerary gets the budget markup, not the sum: 100.00 gives 112.00")
    void mixed() {
        PricedItinerary itinerary = single(search(Set.of(), alpha(offer(ProviderId.ALPHA, "A1", "100.00", "IB", "FR"))));
        assertThat(itinerary.finalPrice().amount().toPlainString()).isEqualTo("112.00");
        assertThat(itinerary.markupPercent()).isEqualByComparingTo("12");
    }

    @Test
    @DisplayName("a full-service itinerary keeps the standard 5%: 100.00 gives 105.00")
    void fullService() {
        PricedItinerary itinerary = single(search(Set.of(), alpha(offer(ProviderId.ALPHA, "A1", "100.00", "IB"))));
        assertThat(itinerary.finalPrice().amount().toPlainString()).isEqualTo("105.00");
        assertThat(itinerary.markupPercent()).isEqualByComparingTo("5");
    }

    @Test
    @DisplayName("a budget itinerary with a blocked origin adds the surcharge unmarked: 157.00")
    void budgetWithBlockedOrigin() {
        PricedItinerary itinerary = single(search(Set.of("PT"), alpha(offer(ProviderId.ALPHA, "A1", "100.00", "FR"))));
        assertThat(itinerary.surcharge().amount()).isEqualByComparingTo("45.00");
        assertThat(itinerary.markupPercent()).isEqualByComparingTo("12");
        assertThat(itinerary.finalPrice().amount().toPlainString()).isEqualTo("157.00");
    }

    @Test
    @DisplayName("the same itinerary from two providers is priced once, from the cheaper offer")
    void sharedItineraryPricedOnce() {
        AggregatedResult result = search(Set.of(), List.of(
                FakeFlightProvider.returning(ProviderId.ALPHA,
                        List.of(offer(ProviderId.ALPHA, "A1", "100.00", "FR"))),
                FakeFlightProvider.returning(ProviderId.BETA,
                        List.of(offer(ProviderId.BETA, "B1", "120.00", "FR"))),
                FakeFlightProvider.returning(ProviderId.GAMMA, List.of())));
        PricedItinerary itinerary = single(result);
        assertThat(itinerary.offer().offerId()).isEqualTo("A1");
        assertThat(itinerary.markupPercent()).isEqualByComparingTo("12");
        assertThat(itinerary.finalPrice().amount().toPlainString()).isEqualTo("112.00");
    }

    @Test
    @DisplayName("provider outcomes are the same for budget and full-service itineraries")
    void outcomesUnchanged() {
        AggregatedResult budget = search(Set.of(), alpha(offer(ProviderId.ALPHA, "A1", "100.00", "FR")));
        AggregatedResult full = search(Set.of(), alpha(offer(ProviderId.ALPHA, "A1", "100.00", "IB")));
        assertThat(statuses(budget)).isEqualTo(statuses(full));
        assertThat(statuses(budget)).containsExactly(
                ProviderId.ALPHA + ":SUCCESS", ProviderId.BETA + ":SUCCESS", ProviderId.GAMMA + ":SUCCESS");
    }

    private static PricedItinerary single(AggregatedResult result) {
        assertThat(result.itineraries()).hasSize(1);
        return result.itineraries().get(0);
    }

    private static List<String> statuses(AggregatedResult result) {
        return result.outcomes().stream().map(o -> o.provider() + ":" + o.status()).toList();
    }

    private static List<FlightProvider> alpha(ProviderOffer alphaOffer) {
        return List.of(
                FakeFlightProvider.returning(ProviderId.ALPHA, List.of(alphaOffer)),
                FakeFlightProvider.returning(ProviderId.BETA, List.of()),
                FakeFlightProvider.returning(ProviderId.GAMMA, List.of()));
    }

    private AggregatedResult search(Set<String> blocked, List<FlightProvider> providers) {
        MarkupPolicy markups = new MarkupPolicy(
                new Markup(new BigDecimal("5")), new Markup(new BigDecimal("12")), FAKE_CARRIERS);
        FuelSurchargePolicy surcharge =
                new FuelSurchargePolicy(FAKE_AIRPORTS, blocked::contains, new BigDecimal("45.00"));
        return new SearchFlights(providers, executor, Duration.ofSeconds(2), markups,
                TestValidators.acceptAll(), surcharge).search(SEARCH);
    }

    /** One segment per carrier, chained in time, from LIS to FCO overall. */
    private static ProviderOffer offer(ProviderId provider, String id, String price, String... carriers) {
        Instant start = Instant.parse("2030-01-15T08:00:00Z");
        String[] stops = new String[carriers.length + 1];
        stops[0] = "LIS";
        stops[carriers.length] = "FCO";
        for (int i = 1; i < carriers.length; i++) {
            stops[i] = "MAD";
        }
        List<FlightSegment> segments = new java.util.ArrayList<>();
        for (int i = 0; i < carriers.length; i++) {
            Instant departure = start.plusSeconds(i * 20_000L);
            segments.add(new FlightSegment(carriers[i], "Carrier " + carriers[i], carriers[i] + (100 + i),
                    stops[i], stops[i + 1], departure, departure.plusSeconds(7_200)));
        }
        return new ProviderOffer(provider, id, segments, new Money(new BigDecimal(price), "EUR"));
    }
}
