package com.ota.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Example tests for {@link CheapestOffers}.
 *
 * <b>Validates: Requirements 2.2, 2.3, 2.9</b>
 */
class CheapestOffersTest {

    private static final Instant MORNING = Instant.parse("2026-01-01T07:00:00Z");
    private static final Instant NOON = Instant.parse("2026-01-01T11:30:00Z");
    private static final Instant EVENING = Instant.parse("2026-01-01T19:00:00Z");

    @Test
    @DisplayName("Alpha and Beta selling the same single-leg itinerary: the cheaper one is kept")
    void sameSingleLegItineraryKeepsCheaper() {
        ProviderOffer alpha = offer(ProviderId.ALPHA, "a1", "100.00", leg("IB3201", "LIS", "MAD", MORNING));
        ProviderOffer beta = offer(ProviderId.BETA, "b1", "90.00", leg("IB3201", "LIS", "MAD", MORNING));

        assertThat(CheapestOffers.select(List.of(alpha, beta))).containsExactly(beta);
        assertThat(CheapestOffers.select(List.of(beta, alpha))).containsExactly(beta);
    }

    @Test
    @DisplayName("Same flight numbers on different departures are different itineraries")
    void differentDeparturesAreDistinct() {
        ProviderOffer morning = offer(ProviderId.ALPHA, "a1", "100.00", leg("IB3201", "LIS", "MAD", MORNING));
        ProviderOffer evening = offer(ProviderId.BETA, "b1", "80.00", leg("IB3201", "LIS", "MAD", EVENING));

        assertThat(CheapestOffers.select(List.of(morning, evening))).containsExactly(morning, evening);
    }

    @Test
    @DisplayName("A two-leg connection sold by two providers collapses to the cheaper one")
    void twoLegConnectionSoldByTwoProviders() {
        ProviderOffer alpha = offer(ProviderId.ALPHA, "a1", "150.00",
                leg("IB3201", "LIS", "MAD", MORNING), leg("IB3202", "MAD", "FCO", NOON));
        ProviderOffer gamma = offer(ProviderId.GAMMA, "g1", "140.00",
                leg("IB3201", "LIS", "MAD", MORNING), leg("IB3202", "MAD", "FCO", NOON));

        assertThat(CheapestOffers.select(List.of(alpha, gamma))).containsExactly(gamma);
    }

    @Test
    @DisplayName("A tie across providers goes to ALPHA regardless of input order")
    void tieAcrossProvidersGoesToAlpha() {
        ProviderOffer alpha = offer(ProviderId.ALPHA, "a1", "100.00", leg("IB3201", "LIS", "MAD", MORNING));
        ProviderOffer beta = offer(ProviderId.BETA, "b1", "100.00", leg("IB3201", "LIS", "MAD", MORNING));

        assertThat(CheapestOffers.select(List.of(beta, alpha))).containsExactly(alpha);
        assertThat(CheapestOffers.select(List.of(alpha, beta))).containsExactly(alpha);
    }

    @Test
    @DisplayName("A tie within one provider keeps the first offer seen")
    void tieWithinOneProviderKeepsFirstSeen() {
        ProviderOffer first = offer(ProviderId.BETA, "b1", "100.00", leg("IB3201", "LIS", "MAD", MORNING));
        ProviderOffer second = offer(ProviderId.BETA, "b2", "100.00", leg("IB3201", "LIS", "MAD", MORNING));

        assertThat(CheapestOffers.select(List.of(first, second))).containsExactly(first);
        assertThat(CheapestOffers.select(List.of(second, first))).containsExactly(second);
    }

    @Test
    @DisplayName("Empty input gives an empty result")
    void emptyInputGivesEmptyResult() {
        assertThat(CheapestOffers.select(List.of())).isEmpty();
    }

    private static ProviderOffer offer(ProviderId provider, String id, String amount, FlightSegment... segments) {
        return new ProviderOffer(provider, id, List.of(segments), new Money(new BigDecimal(amount), "EUR"));
    }

    private static FlightSegment leg(String flightNumber, String origin, String destination, Instant departure) {
        return new FlightSegment("IB", "Iberia", flightNumber, origin, destination,
                departure, departure.plusSeconds(3600));
    }
}
