package com.ota.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MarkupAndPricedItineraryTest {

    private static final Money HUNDRED_EUR = new Money(new BigDecimal("100.00"), "EUR");
    private static final Money EUR_ZERO = new Money(BigDecimal.ZERO, "EUR");

    private static ProviderOffer offer(Money price) {
        FlightSegment segment = new FlightSegment("IB", "Iberia", "IB3201", "LIS", "MAD",
                Instant.parse("2026-01-01T07:00:00Z"), Instant.parse("2026-01-01T09:00:00Z"));
        return new ProviderOffer(ProviderId.ALPHA, "A-1", List.of(segment), price);
    }

    @ParameterizedTest
    @CsvSource({
        "100.00, 5, 105.00",
        "224.67, 5, 235.90",
        "100.00, 10, 110.00",
        "100.00, 0, 100.00"
    })
    void appliesMarkupWithHalfUpRounding(String base, String percent, String expected) {
        Money result = new Markup(new BigDecimal(percent)).applyTo(new Money(new BigDecimal(base), "EUR"));

        assertThat(result).isEqualTo(new Money(new BigDecimal(expected), "EUR"));
    }

    @Test
    void keepsTheBaseCurrency() {
        Money result = new Markup(new BigDecimal("5")).applyTo(new Money(new BigDecimal("10.00"), "USD"));

        assertThat(result.currency()).isEqualTo("USD");
    }

    @Test
    void acceptsTheBounds() {
        assertThat(new Markup(BigDecimal.ZERO).percent()).isEqualByComparingTo("0");
        assertThat(new Markup(new BigDecimal("100")).percent()).isEqualByComparingTo("100");
    }

    @Test
    void rejectsNullPercent() {
        assertThatThrownBy(() -> new Markup(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsNegativePercent() {
        assertThatThrownBy(() -> new Markup(new BigDecimal("-1")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsPercentAboveOneHundred() {
        assertThatThrownBy(() -> new Markup(new BigDecimal("100.01")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void pricedItineraryExposesOfferBaseMarkupSurchargeAndFinalPrice() {
        ProviderOffer offer = offer(HUNDRED_EUR);
        PricedItinerary priced = PricedItinerary.of(offer, new Markup(new BigDecimal("5")), EUR_ZERO);

        assertThat(priced.itineraryId()).isEqualTo(ItineraryKey.of(offer).asText());
        assertThat(priced.offer()).isSameAs(offer);
        assertThat(priced.basePrice()).isEqualTo(HUNDRED_EUR);
        assertThat(priced.markupPercent()).isEqualByComparingTo("5");
        assertThat(priced.surcharge()).isEqualTo(EUR_ZERO);
        assertThat(priced.finalPrice()).isEqualTo(new Money(new BigDecimal("105.00"), "EUR"));
    }

    @Test
    void surchargeIsAddedAfterTheMarkup() {
        Money surcharge = new Money(new BigDecimal("45.00"), "EUR");

        PricedItinerary priced = PricedItinerary.of(offer(HUNDRED_EUR), new Markup(new BigDecimal("5")), surcharge);
        PricedItinerary rounded = PricedItinerary.of(
                offer(new Money(new BigDecimal("224.67"), "EUR")), new Markup(new BigDecimal("5")), surcharge);

        assertThat(priced.finalPrice()).isEqualTo(new Money(new BigDecimal("150.00"), "EUR"));
        assertThat(rounded.finalPrice()).isEqualTo(new Money(new BigDecimal("280.90"), "EUR"));
    }

    @ParameterizedTest
    @CsvSource({
        "100.00, 5, 45.00, 150.00",
        "224.67, 5, 0.00, 235.90",
        "224.67, 5, 45.00, 280.90"
    })
    void finalPriceIsMarkedUpBaseplusSurcharge(String base, String percent, String surcharge, String expected) {
        PricedItinerary priced = PricedItinerary.of(
                offer(new Money(new BigDecimal(base), "EUR")),
                new Markup(new BigDecimal(percent)),
                new Money(new BigDecimal(surcharge), "EUR"));

        assertThat(priced.finalPrice()).isEqualTo(new Money(new BigDecimal(expected), "EUR"));
        assertThat(priced.surcharge()).isEqualTo(new Money(new BigDecimal(surcharge), "EUR"));
    }

    @Test
    void pricedItineraryOfRejectsNulls() {
        assertThatThrownBy(() -> PricedItinerary.of(null, new Markup(BigDecimal.ONE), EUR_ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PricedItinerary.of(offer(HUNDRED_EUR), null, EUR_ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PricedItinerary.of(offer(HUNDRED_EUR), new Markup(BigDecimal.ONE), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void pricedItineraryRejectsNullComponentsAndBlankId() {
        ProviderOffer offer = offer(HUNDRED_EUR);
        BigDecimal five = new BigDecimal("5");
        Money finalPrice = new Money(new BigDecimal("105.00"), "EUR");

        assertThatThrownBy(() -> new PricedItinerary(" ", offer, HUNDRED_EUR, five, EUR_ZERO, finalPrice))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PricedItinerary(null, offer, HUNDRED_EUR, five, EUR_ZERO, finalPrice))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PricedItinerary("id", null, HUNDRED_EUR, five, EUR_ZERO, finalPrice))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PricedItinerary("id", offer, null, five, EUR_ZERO, finalPrice))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PricedItinerary("id", offer, HUNDRED_EUR, null, EUR_ZERO, finalPrice))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PricedItinerary("id", offer, HUNDRED_EUR, five, null, finalPrice))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PricedItinerary("id", offer, HUNDRED_EUR, five, EUR_ZERO, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void pricedItineraryRejectsBasePriceDifferentFromOfferPrice() {
        ProviderOffer offer = offer(HUNDRED_EUR);
        Money other = new Money(new BigDecimal("99.00"), "EUR");

        assertThatThrownBy(() -> new PricedItinerary("id", offer, other, BigDecimal.ONE, EUR_ZERO, other))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void pricedItineraryRejectsSurchargeInAnotherCurrency() {
        ProviderOffer offer = offer(HUNDRED_EUR);
        Money usdZero = new Money(BigDecimal.ZERO, "USD");

        assertThatThrownBy(() -> PricedItinerary.of(offer, new Markup(BigDecimal.ONE), usdZero))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PricedItinerary(
                        "id", offer, HUNDRED_EUR, BigDecimal.ZERO, usdZero, HUNDRED_EUR))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void pricedItineraryRejectsFinalPriceDifferentFromTheFormula() {
        ProviderOffer offer = offer(HUNDRED_EUR);
        Money surcharge = new Money(new BigDecimal("45.00"), "EUR");

        assertThatThrownBy(() -> new PricedItinerary("id", offer, HUNDRED_EUR, new BigDecimal("5"), surcharge, HUNDRED_EUR))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
