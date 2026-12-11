package com.ota.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class DomainModelTest {

    private static final Instant DEPARTURE = Instant.parse("2030-01-01T10:00:00Z");
    private static final Instant ARRIVAL = Instant.parse("2030-01-01T12:00:00Z");

    private static FlightSegment segment() {
        return new FlightSegment("IB", "Iberia", "IB123", "MAD", "LHR", DEPARTURE, ARRIVAL);
    }

    @Test
    void offerWithoutSegmentsIsRejectedNamingOfferAndField() {
        Money price = new Money(new BigDecimal("10.00"), "EUR");

        assertThatThrownBy(() -> new ProviderOffer(ProviderId.ALPHA, "offer-1", List.of(), price))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("offer-1")
                .hasMessageContaining("segments");
        assertThatThrownBy(() -> new ProviderOffer(ProviderId.ALPHA, "offer-1", null, price))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("segments");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  "})
    void blankSegmentTextFieldsAreRejected(String blank) {
        assertThatThrownBy(() -> new FlightSegment(blank, "Iberia", "IB123", "MAD", "LHR", DEPARTURE, ARRIVAL))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("carrierCode");
        assertThatThrownBy(() -> new FlightSegment("IB", blank, "IB123", "MAD", "LHR", DEPARTURE, ARRIVAL))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("carrierName");
        assertThatThrownBy(() -> new FlightSegment("IB", "Iberia", blank, "MAD", "LHR", DEPARTURE, ARRIVAL))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("flightNumber");
        assertThatThrownBy(() -> new FlightSegment("IB", "Iberia", "IB123", blank, "LHR", DEPARTURE, ARRIVAL))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("origin");
        assertThatThrownBy(() -> new FlightSegment("IB", "Iberia", "IB123", "MAD", blank, DEPARTURE, ARRIVAL))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("destination");
    }

    @Test
    void missingInstantsAreRejected() {
        assertThatThrownBy(() -> new FlightSegment("IB", "Iberia", "IB123", "MAD", "LHR", null, ARRIVAL))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("departure");
        assertThatThrownBy(() -> new FlightSegment("IB", "Iberia", "IB123", "MAD", "LHR", DEPARTURE, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("arrival");
    }

    @Test
    void lowerCaseCodesAreNormalisedToUpperCase() {
        FlightSegment segment = new FlightSegment(" ib ", "Iberia", "IB123", "mad", "lhr", DEPARTURE, ARRIVAL);

        assertThat(segment.carrierCode()).isEqualTo("IB");
        assertThat(segment.origin()).isEqualTo("MAD");
        assertThat(segment.destination()).isEqualTo("LHR");
    }

    @Test
    void flightNumberWithoutCarrierPrefixIsRejected() {
        assertThatThrownBy(() -> new FlightSegment("IB", "Iberia", "BA123", "MAD", "LHR", DEPARTURE, ARRIVAL))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("flightNumber")
                .hasMessageContaining("BA123");
    }

    @Test
    void validOfferKeepsSegmentsImmutable() {
        Money price = new Money(new BigDecimal("10.00"), "EUR");
        ProviderOffer offer = new ProviderOffer(ProviderId.BETA, "o", List.of(segment()), price);

        assertThatThrownBy(() -> offer.segments().add(segment()))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void offerWithNullSegmentIsRejected() {
        Money price = new Money(new BigDecimal("10.00"), "EUR");
        List<FlightSegment> withNull = java.util.Arrays.asList(segment(), null);

        assertThatThrownBy(() -> new ProviderOffer(ProviderId.ALPHA, "offer-2", withNull, price))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("offer-2");
    }

    @Test
    void moneyAmountIsNormalisedToScaleTwo() {
        assertThat(new Money(new BigDecimal("10"), "EUR").amount()).isEqualTo(new BigDecimal("10.00"));
        assertThat(new Money(new BigDecimal("10.5"), "EUR").amount().scale()).isEqualTo(2);
        assertThat(new Money(new BigDecimal("10.50"), "EUR").amount()).isEqualTo(new BigDecimal("10.50"));
    }

    @Test
    void moneyWithLostCentsIsRejected() {
        assertThatThrownBy(() -> new Money(new BigDecimal("10.005"), "EUR"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("10.005");
    }

    @Test
    void moneyTrailingZerosBeyondTwoDecimalsAreNotLostCents() {
        assertThat(new Money(new BigDecimal("10.500"), "EUR").amount()).isEqualTo(new BigDecimal("10.50"));
    }
}
