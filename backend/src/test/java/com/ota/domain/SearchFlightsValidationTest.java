package com.ota.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Integration and log tests for {@link SearchFlights} with the standard {@link ItineraryValidator}.
 *
 * <p><b>Validates: Requirements 5.3, 5.4, 5.6, 6.1, 6.2, 6.3, 6.4, 10.5</b>
 */
class SearchFlightsValidationTest {

    private static final FlightSearch SEARCH = new FlightSearch("BCN", "LHR", LocalDate.of(2030, 1, 15));
    private static final Duration TIMEOUT = Duration.ofSeconds(2);
    private static final Markup MARKUP = new Markup(new BigDecimal("5"));
    private static final Instant DEPARTURE = Instant.parse("2030-01-15T08:00:00Z");
    private static final Instant ARRIVAL = Instant.parse("2030-01-15T10:00:00Z");

    private final List<LogRecord> records = new CopyOnWriteArrayList<>();
    private final Logger logger = Logger.getLogger(SearchFlights.class.getName());
    private final Handler handler = new Handler() {
        @Override
        public void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    };
    private Level originalLevel;
    private ExecutorService executor;

    @BeforeEach
    void setUp() {
        executor = Executors.newVirtualThreadPerTaskExecutor();
        originalLevel = logger.getLevel();
        logger.setLevel(Level.ALL);
        logger.addHandler(handler);
    }

    @AfterEach
    void tearDown() {
        logger.removeHandler(handler);
        logger.setLevel(originalLevel);
        executor.close();
    }

    @Test
    @DisplayName("valid offers are returned and rejected offers are dropped, with provider outcomes still SUCCESS")
    void mixedOffersKeepOnlyValid() {
        AggregatedResult result = search(
                FakeFlightProvider.returning(ProviderId.ALPHA, List.of(
                        offer(ProviderId.ALPHA, "A1", "IB100", "BCN", "LHR", DEPARTURE, ARRIVAL, "100.00"),
                        offer(ProviderId.ALPHA, "A2", "IB200", "BCN", "LHR", DEPARTURE, DEPARTURE.minusSeconds(600), "10.00"))),
                FakeFlightProvider.returning(ProviderId.BETA, List.of(
                        offer(ProviderId.BETA, "B1", "IB300", "BCN", "BCN", DEPARTURE, ARRIVAL, "20.00"))),
                FakeFlightProvider.returning(ProviderId.GAMMA, List.of()));

        assertThat(result.itineraries().stream().map(i -> i.offer().offerId()).toList()).containsExactly("A1");
        assertThat(result.outcomes().stream().map(ProviderOutcome::status).toList()).containsOnly(
                ProviderOutcome.Status.SUCCESS);
        assertThat(result.outcomes()).hasSize(3);
    }

    @Test
    @DisplayName("only valid offers give the same result as before validation")
    void onlyValidOffersAreAllReturned() {
        AggregatedResult result = search(
                FakeFlightProvider.returning(ProviderId.ALPHA, List.of(
                        offer(ProviderId.ALPHA, "A1", "IB100", "BCN", "LHR", DEPARTURE, ARRIVAL, "100.00"))),
                FakeFlightProvider.returning(ProviderId.BETA, List.of(
                        offer(ProviderId.BETA, "B1", "IB300", "BCN", "LHR", DEPARTURE, ARRIVAL, "50.00"))),
                FakeFlightProvider.returning(ProviderId.GAMMA, List.of()));

        assertThat(result.itineraries().stream().map(i -> i.offer().offerId()).toList())
                .containsExactlyInAnyOrder("A1", "B1");
    }

    @Test
    @DisplayName("the same key valid from one provider and invalid and cheaper from another returns the valid one")
    void validOfferWinsOverCheaperInvalidOfferWithSameKey() {
        AggregatedResult result = search(
                FakeFlightProvider.returning(ProviderId.ALPHA, List.of(
                        offer(ProviderId.ALPHA, "A1", "IB100", "BCN", "LHR", DEPARTURE, ARRIVAL, "100.00"))),
                FakeFlightProvider.returning(ProviderId.BETA, List.of(
                        offer(ProviderId.BETA, "B1", "IB100", "BCN", "LHR", DEPARTURE, DEPARTURE.minusSeconds(60), "10.00"))),
                FakeFlightProvider.returning(ProviderId.GAMMA, List.of()));

        assertThat(result.itineraries()).hasSize(1);
        PricedItinerary itinerary = result.itineraries().get(0);
        assertThat(itinerary.offer().offerId()).isEqualTo("A1");
        assertThat(itinerary.finalPrice().amount().toPlainString()).isEqualTo("105.00");
    }

    @Test
    @DisplayName("when every offer is rejected there are no itineraries and one SUCCESS outcome per provider")
    void allRejectedYieldsEmptyItinerariesAndSuccessOutcomes() {
        AggregatedResult result = search(
                FakeFlightProvider.returning(ProviderId.ALPHA, List.of(
                        offer(ProviderId.ALPHA, "A1", "IB100", "BCN", "LHR", DEPARTURE, DEPARTURE.minusSeconds(60), "100.00"))),
                FakeFlightProvider.returning(ProviderId.BETA, List.of(
                        offer(ProviderId.BETA, "B1", "IB300", "BCN", "BCN", DEPARTURE, ARRIVAL, "50.00"))),
                FakeFlightProvider.returning(ProviderId.GAMMA, List.of(
                        offer(ProviderId.GAMMA, "G1", "IB400", "BCN", "LHR", ARRIVAL, DEPARTURE, "70.00"))));

        assertThat(result.itineraries()).isEmpty();
        assertThat(result.outcomes().stream().map(ProviderOutcome::provider).toList())
                .containsExactly(ProviderId.ALPHA, ProviderId.BETA, ProviderId.GAMMA);
        assertThat(result.outcomes().stream().map(ProviderOutcome::status).toList()).containsOnly(
                ProviderOutcome.Status.SUCCESS);
    }

    @Test
    @DisplayName("the debug log counts received, rejected and rejected per rule, once per rule for a multi-rule offer")
    void logCountsRejectedOffersPerRule() {
        search(
                FakeFlightProvider.returning(ProviderId.ALPHA, List.of(
                        offer(ProviderId.ALPHA, "A1", "IB100", "BCN", "LHR", DEPARTURE, ARRIVAL, "100.00"),
                        // breaks ARRIVAL_NOT_AFTER_DEPARTURE only
                        offer(ProviderId.ALPHA, "A2", "IB200", "BCN", "LHR", DEPARTURE, DEPARTURE, "10.00"))),
                FakeFlightProvider.returning(ProviderId.BETA, List.of(
                        // breaks ARRIVAL_NOT_AFTER_DEPARTURE and SAME_ORIGIN_AND_DESTINATION
                        offer(ProviderId.BETA, "B1", "IB300", "BCN", "BCN", DEPARTURE, DEPARTURE, "20.00"))),
                FakeFlightProvider.returning(ProviderId.GAMMA, List.of()));

        String message = singleDebugMessage();
        assertThat(message).contains("received 3 offers, rejected 2 invalid "
                + "{ARRIVAL_NOT_AFTER_DEPARTURE=2, SAME_ORIGIN_AND_DESTINATION=1}, dropped 0 duplicates");
    }

    @Test
    @DisplayName("the debug log reports a rejected count of zero when every offer is valid")
    void logReportsZeroRejected() {
        search(
                FakeFlightProvider.returning(ProviderId.ALPHA, List.of(
                        offer(ProviderId.ALPHA, "A1", "IB100", "BCN", "LHR", DEPARTURE, ARRIVAL, "100.00"))),
                FakeFlightProvider.returning(ProviderId.BETA, List.of()),
                FakeFlightProvider.returning(ProviderId.GAMMA, List.of()));

        assertThat(singleDebugMessage()).contains("received 1 offers, rejected 0 invalid {}, dropped 0 duplicates");
    }

    @Test
    @DisplayName("the debug log contains neither prices nor the markup")
    void logContainsNoPrices() {
        search(
                FakeFlightProvider.returning(ProviderId.ALPHA, List.of(
                        offer(ProviderId.ALPHA, "A1", "IB100", "BCN", "LHR", DEPARTURE, ARRIVAL, "123.45"),
                        offer(ProviderId.ALPHA, "A2", "IB200", "BCN", "LHR", DEPARTURE, DEPARTURE, "678.90"))),
                FakeFlightProvider.returning(ProviderId.BETA, List.of()),
                FakeFlightProvider.returning(ProviderId.GAMMA, List.of()));

        assertThat(singleDebugMessage())
                .doesNotContain("123.45", "129.62", "678.90", "712.84", "EUR", "markup", "Markup");
    }

    private String singleDebugMessage() {
        List<LogRecord> debug = records.stream().filter(r -> r.getLevel().equals(Level.FINE)).toList();
        assertThat(debug).hasSize(1);
        return debug.get(0).getMessage();
    }

    private AggregatedResult search(FlightProvider... providers) {
        return new SearchFlights(List.of(providers), executor, TIMEOUT, TestPolicies.markup(MARKUP),
                ItineraryValidator.standard(LayoverPolicy.defaults()), TestPolicies.noSurcharge()).search(SEARCH);
    }

    private static ProviderOffer offer(ProviderId provider, String offerId, String flightNumber, String origin,
                                       String destination, Instant departure, Instant arrival, String price) {
        return new ProviderOffer(provider, offerId, List.of(new FlightSegment(
                "IB", "Iberia", flightNumber, origin, destination, departure, arrival)),
                new Money(new BigDecimal(price), "EUR"));
    }
}
