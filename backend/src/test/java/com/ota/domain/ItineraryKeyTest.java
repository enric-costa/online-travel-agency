package com.ota.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Example tests for {@link ItineraryKey}.
 *
 * <b>Validates: Requirements 1.7, 1.10</b>
 */
class ItineraryKeyTest {

    private static final Instant DEPARTURE = Instant.parse("2026-01-01T07:00:00Z");

    @Test
    @DisplayName("Z form and offset form of the same instant give equal keys and text")
    void sameInstantInDifferentNotationsGivesEqualKeys() {
        Instant fromZ = OffsetDateTime.parse("2026-01-01T07:00:00Z").toInstant();
        Instant fromOffset = OffsetDateTime.parse("2026-01-01T08:00:00+01:00").toInstant();

        ItineraryKey zKey = ItineraryKey.of(offer(segment("IB", "IB3201", "LIS", "MAD", fromZ)));
        ItineraryKey offsetKey = ItineraryKey.of(offer(segment("IB", "IB3201", "LIS", "MAD", fromOffset)));

        assertThat(offsetKey).isEqualTo(zKey);
        assertThat(offsetKey.asText()).isEqualTo(zKey.asText());
    }

    @Test
    @DisplayName("asText of a two-segment itinerary is exact")
    void asTextOfTwoSegmentItineraryIsExact() {
        ProviderOffer offer = offer(
                segment("IB", "IB3201", "LIS", "MAD", Instant.parse("2026-01-01T07:00:00Z")),
                segment("IB", "IB3202", "MAD", "FCO", Instant.parse("2026-01-01T11:30:00Z")));

        assertThat(ItineraryKey.of(offer).asText())
                .isEqualTo("IB|IB3201|LIS|MAD|2026-01-01T07:00:00Z>IB|IB3202|MAD|FCO|2026-01-01T11:30:00Z");
    }

    @Test
    @DisplayName("Delimiters and percent signs in a flight number are percent-encoded")
    void flightNumberWithDelimitersIsEscaped() {
        assertThat(textWithFlightNumber("IB12|3"))
                .isEqualTo("IB|IB12%7C3|LIS|MAD|2026-01-01T07:00:00Z");
        assertThat(textWithFlightNumber("IB1>2"))
                .isEqualTo("IB|IB1%3E2|LIS|MAD|2026-01-01T07:00:00Z");
        assertThat(textWithFlightNumber("IB1%2"))
                .isEqualTo("IB|IB1%252|LIS|MAD|2026-01-01T07:00:00Z");
    }

    @Test
    @DisplayName("A flight number containing a delimiter cannot collide with its encoded form")
    void escapedAndLiteralFlightNumbersDiffer() {
        assertThat(textWithFlightNumber("IB1|2")).isNotEqualTo(textWithFlightNumber("IB1%7C2"));
    }

    @Test
    @DisplayName("Null and empty input are rejected")
    void rejectsNullAndEmptyInput() {
        assertThatThrownBy(() -> ItineraryKey.of(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ItineraryKey(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ItineraryKey(List.of())).isInstanceOf(IllegalArgumentException.class);
    }

    private static String textWithFlightNumber(String flightNumber) {
        return ItineraryKey.of(offer(segment("IB", flightNumber, "LIS", "MAD", DEPARTURE))).asText();
    }

    private static FlightSegment segment(
            String carrier, String flightNumber, String origin, String destination, Instant departure) {
        return new FlightSegment(
                carrier, "Iberia", flightNumber, origin, destination, departure, departure.plusSeconds(3600));
    }

    private static ProviderOffer offer(FlightSegment... segments) {
        return new ProviderOffer(
                ProviderId.ALPHA, "offer-1", List.of(segments), new Money(new BigDecimal("100.00"), "EUR"));
    }
}
