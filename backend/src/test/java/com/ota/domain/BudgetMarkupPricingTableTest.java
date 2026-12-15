package com.ota.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Example tests of the pricing table, pricing offers through {@link MarkupPolicy} and
 * {@link PricedItinerary#of}.
 *
 * <p><b>Validates: Requirements 4.2, 4.3, 4.4, 4.5, 4.6, 4.7</b>
 */
class BudgetMarkupPricingTableTest {

    private static final Instant T0 = Instant.parse("2030-01-01T08:00:00Z");
    private static final Map<String, CarrierType> TYPES = Map.of(
            "IB", CarrierType.FULL_SERVICE,
            "FR", CarrierType.BUDGET,
            "VY", CarrierType.BUDGET);
    private static final MarkupPolicy POLICY = new MarkupPolicy(
            new Markup(new BigDecimal("5")),
            new Markup(new BigDecimal("12")),
            code -> Optional.ofNullable(TYPES.get(code)));

    private static ProviderOffer offer(String price, String... carriers) {
        List<FlightSegment> segments = new ArrayList<>();
        for (int i = 0; i < carriers.length; i++) {
            Instant departure = T0.plusSeconds(i * 20_000L);
            segments.add(new FlightSegment(carriers[i], "Carrier " + i, carriers[i] + (100 + i),
                    "MAD", "LHR", departure, departure.plusSeconds(7_200)));
        }
        return new ProviderOffer(ProviderId.ALPHA, "A-1", segments, new Money(new BigDecimal(price), "EUR"));
    }

    private static PricedItinerary price(ProviderOffer offer, String surcharge) {
        return PricedItinerary.of(offer, POLICY.markupFor(offer), new Money(new BigDecimal(surcharge), "EUR"));
    }

    @Test
    void fullServiceCarrierPaysFivePercent() {
        PricedItinerary priced = price(offer("100.00", "IB"), "0.00");

        assertThat(priced.finalPrice()).isEqualTo(new Money(new BigDecimal("105.00"), "EUR"));
        assertThat(priced.markupPercent()).isEqualByComparingTo("5");
    }

    @Test
    void budgetCarrierPaysTwelvePercent() {
        PricedItinerary priced = price(offer("100.00", "FR"), "0.00");

        assertThat(priced.finalPrice()).isEqualTo(new Money(new BigDecimal("112.00"), "EUR"));
        assertThat(priced.markupPercent()).isEqualByComparingTo("12");
    }

    @Test
    void mixedItineraryReplacesStandardMarkupWithBudgetMarkup() {
        PricedItinerary priced = price(offer("100.00", "IB", "FR"), "0.00");

        assertThat(priced.finalPrice()).isEqualTo(new Money(new BigDecimal("112.00"), "EUR"));
        assertThat(priced.markupPercent()).isEqualByComparingTo("12");
    }

    @Test
    void surchargeIsAddedAfterBudgetMarkupWithoutBeingMarkedUp() {
        PricedItinerary priced = price(offer("100.00", "FR"), "45.00");

        assertThat(priced.finalPrice()).isEqualTo(new Money(new BigDecimal("157.00"), "EUR"));
        assertThat(priced.markupPercent()).isEqualByComparingTo("12");
    }

    @Test
    void budgetMarkupRoundsHalfUpToTwoDecimals() {
        PricedItinerary priced = price(offer("224.67", "VY"), "0.00");

        assertThat(priced.finalPrice()).isEqualTo(new Money(new BigDecimal("251.63"), "EUR"));
        assertThat(priced.markupPercent()).isEqualByComparingTo("12");
    }
}
