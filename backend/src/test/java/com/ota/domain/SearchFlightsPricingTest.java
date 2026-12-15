package com.ota.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.OptionalInt;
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
 * Example tests for selection and pricing inside {@link SearchFlights}.
 *
 * <p><b>Validates: Requirements 3.4, 5.3, 5.4, 5.6</b>
 */
class SearchFlightsPricingTest {

    private static final FlightSearch SEARCH = new FlightSearch("BCN", "LHR", LocalDate.of(2030, 1, 15));
    private static final Duration TIMEOUT = Duration.ofMillis(200);
    private static final Markup MARKUP = new Markup(new BigDecimal("5"));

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
    @DisplayName("a failing provider is left out, the others are priced, and its outcome is kept")
    void failingProviderIsLeftOut() {
        AggregatedResult result = search(
                FakeFlightProvider.returning(ProviderId.ALPHA, List.of(offer(ProviderId.ALPHA, "A1", "IB100", "100.00"))),
                FakeFlightProvider.throwing(ProviderId.BETA,
                        new ProviderCommunicationException(ProviderId.BETA, OptionalInt.of(503), "down", null)),
                FakeFlightProvider.returning(ProviderId.GAMMA, List.of(offer(ProviderId.GAMMA, "G1", "IB200", "80.00"))));

        assertThat(result.itineraries().stream().map(i -> i.offer().offerId()).toList())
                .containsExactlyInAnyOrder("A1", "G1");
        assertThat(result.itineraries().stream().map(i -> i.finalPrice().amount().toPlainString()).toList())
                .containsExactlyInAnyOrder("105.00", "84.00");
        assertThat(result.outcomes().stream().map(ProviderOutcome::status).toList()).containsExactly(
                ProviderOutcome.Status.SUCCESS, ProviderOutcome.Status.FAILED, ProviderOutcome.Status.SUCCESS);
    }

    @Test
    @DisplayName("a timed-out provider is left out, the others are priced, and its outcome is kept")
    void timedOutProviderIsLeftOut() {
        AggregatedResult result = search(
                FakeFlightProvider.returning(ProviderId.ALPHA, List.of(offer(ProviderId.ALPHA, "A1", "IB100", "100.00"))),
                FakeFlightProvider.returningAfter(ProviderId.BETA, Duration.ofSeconds(2),
                        List.of(offer(ProviderId.BETA, "B1", "IB300", "50.00"))),
                FakeFlightProvider.returning(ProviderId.GAMMA, List.of()));

        assertThat(result.itineraries()).hasSize(1);
        assertThat(result.itineraries().get(0).offer().offerId()).isEqualTo("A1");
        assertThat(result.outcomes().stream().map(ProviderOutcome::status).toList()).containsExactly(
                ProviderOutcome.Status.SUCCESS, ProviderOutcome.Status.TIMED_OUT, ProviderOutcome.Status.SUCCESS);
    }

    @Test
    @DisplayName("when every provider fails or returns nothing there are no itineraries")
    void allFailOrEmptyYieldsNoItineraries() {
        AggregatedResult result = search(
                FakeFlightProvider.throwing(ProviderId.ALPHA, new IllegalStateException("boom")),
                FakeFlightProvider.returning(ProviderId.BETA, List.of()),
                FakeFlightProvider.returningAfter(ProviderId.GAMMA, Duration.ofSeconds(2),
                        List.of(offer(ProviderId.GAMMA, "G1", "IB200", "80.00"))));

        assertThat(result.itineraries()).isEmpty();
        assertThat(result.outcomes().stream().map(ProviderOutcome::status).toList()).containsExactly(
                ProviderOutcome.Status.FAILED, ProviderOutcome.Status.SUCCESS, ProviderOutcome.Status.TIMED_OUT);
    }

    @Test
    @DisplayName("the same itinerary from Alpha at 100 and Beta at 120 yields one Alpha result at 105.00")
    void duplicateItineraryKeepsCheapestAndLogsCounts() {
        AggregatedResult result = search(
                FakeFlightProvider.returning(ProviderId.ALPHA, List.of(offer(ProviderId.ALPHA, "A1", "IB100", "100.00"))),
                FakeFlightProvider.returning(ProviderId.BETA, List.of(offer(ProviderId.BETA, "B1", "IB100", "120.00"))),
                FakeFlightProvider.returning(ProviderId.GAMMA, List.of()));

        assertThat(result.itineraries()).hasSize(1);
        PricedItinerary itinerary = result.itineraries().get(0);
        assertThat(itinerary.offer().provider()).isEqualTo(ProviderId.ALPHA);
        assertThat(itinerary.basePrice().amount()).isEqualByComparingTo("100.00");
        assertThat(itinerary.finalPrice().amount().toPlainString()).isEqualTo("105.00");

        List<LogRecord> debug = records.stream().filter(r -> r.getLevel().equals(Level.FINE)).toList();
        assertThat(debug).hasSize(1);
        assertThat(debug.get(0).getMessage()).contains("received 2 offers, rejected 0 invalid {}, dropped 1 duplicates");
    }

    private AggregatedResult search(FlightProvider... providers) {
        return new SearchFlights(List.of(providers), executor, TIMEOUT, TestPolicies.markup(MARKUP),
                TestValidators.acceptAll(), TestPolicies.noSurcharge()).search(SEARCH);
    }

    private static ProviderOffer offer(ProviderId provider, String offerId, String flightNumber, String price) {
        return new ProviderOffer(provider, offerId, List.of(new FlightSegment(
                "IB", "Iberia", flightNumber, "BCN", "LHR",
                Instant.parse("2030-01-15T08:00:00Z"), Instant.parse("2030-01-15T10:00:00Z"))),
                new Money(new BigDecimal(price), "EUR"));
    }
}
