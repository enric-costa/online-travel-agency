package com.ota.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Random;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class MarkupFormulaPropertyTest {

    private static final int CASES = 200;
    private static final String[] CURRENCIES = {"EUR", "USD", "GBP", "JPY", "CHF"};

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 3.1, 3.2, 3.7</b>
     */
    @DisplayName("Feature: 007_cheapest_itinerary_with_markup, Property 7: The final price follows the markup "
            + "formula")
    @ParameterizedTest(name = "Feature: 007_cheapest_itinerary_with_markup, Property 7: The final price follows "
            + "the markup formula [seed={0}]")
    @MethodSource("seeds")
    void finalPriceFollowsTheMarkupFormula(long seed) {
        Random random = new Random(seed);
        // Edge cases first, so every run covers the boundaries, then random values.
        BigDecimal baseAmount = switch ((int) (seed % 5)) {
            case 1 -> BigDecimal.ZERO;
            case 2 -> new BigDecimal("99999.99");
            default -> cents(random.nextInt(10_000_000));
        };
        BigDecimal percent = switch ((int) (seed % 7)) {
            case 1 -> BigDecimal.ZERO;
            case 2 -> new BigDecimal("100.00");
            default -> BigDecimal.valueOf(random.nextInt(10_001), 2);
        };
        Money base = new Money(baseAmount, CURRENCIES[random.nextInt(CURRENCIES.length)]);

        Money result = new Markup(percent).applyTo(base);

        // Independent computation: the exact product, rounded once at the end.
        BigDecimal expected = base.amount()
                .multiply(BigDecimal.ONE.add(percent.divide(BigDecimal.valueOf(100))))
                .setScale(2, RoundingMode.HALF_UP);
        assertThat(result.amount()).isEqualByComparingTo(expected);
        assertThat(result.amount().scale()).isEqualTo(2);
        assertThat(result.currency()).isEqualTo(base.currency());
        assertThat(result.amount()).isGreaterThanOrEqualTo(base.amount());
        if (percent.signum() == 0) {
            assertThat(result.amount()).isEqualByComparingTo(base.amount());
        }
    }

    private static BigDecimal cents(int value) {
        return BigDecimal.valueOf(value, 2);
    }
}
