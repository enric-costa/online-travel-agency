package com.ota.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Random;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class FinalPriceSurchargeFormulaPropertyTest {

    private static final int CASES = 150;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final String[] CURRENCIES = {"EUR", "USD", "GBP"};

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 4.1, 4.2, 4.8, 4.9</b>
     */
    @DisplayName("Feature: 017_dynamic_fuel_surcharge_blocklist, Property 3: The final price follows the surcharge formula")
    @ParameterizedTest(name = "Feature: 017_dynamic_fuel_surcharge_blocklist, Property 3: The final price follows "
            + "the surcharge formula [seed={0}]")
    @MethodSource("seeds")
    void finalPriceIsRoundedMarkedUpBasePlusSurcharge(long seed) {
        Random random = new Random(seed);
        String currency = CURRENCIES[random.nextInt(CURRENCIES.length)];
        Money base = new Money(BigDecimal.valueOf(random.nextInt(10_000_000), 2), currency);
        BigDecimal percent = BigDecimal.valueOf(random.nextInt(10_001), 2);
        Money surcharge = new Money(BigDecimal.valueOf(random.nextInt(100_001), 2), currency);
        ProviderOffer offer = offer(base);

        PricedItinerary priced = PricedItinerary.of(offer, new Markup(percent), surcharge);

        BigDecimal markedUp = base.amount()
                .multiply(BigDecimal.ONE.add(percent.divide(HUNDRED)))
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal expected = markedUp.add(surcharge.amount());
        assertThat(priced.finalPrice().amount()).isEqualByComparingTo(expected);
        assertThat(priced.finalPrice().currency()).isEqualTo(currency);
        assertThat(priced.finalPrice().amount()).isGreaterThanOrEqualTo(base.amount());

        PricedItinerary noSurcharge = PricedItinerary.of(offer, new Markup(percent),
                new Money(BigDecimal.ZERO, currency));
        assertThat(noSurcharge.finalPrice().amount()).isEqualByComparingTo(markedUp);
        assertThat(noSurcharge.finalPrice()).isEqualTo(new Markup(percent).applyTo(base));
    }

    private static ProviderOffer offer(Money price) {
        FlightSegment segment = new FlightSegment("IB", "Iberia", "IB3201", "LIS", "MAD",
                Instant.parse("2030-01-01T07:00:00Z"), Instant.parse("2030-01-01T09:00:00Z"));
        return new ProviderOffer(ProviderId.ALPHA, "A-1", List.of(segment), price);
    }
}
