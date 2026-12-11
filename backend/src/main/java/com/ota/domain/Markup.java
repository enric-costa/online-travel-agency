package com.ota.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * The OTA margin added on top of a provider price, as a percentage between 0 and 100 inclusive.
 */
public record Markup(BigDecimal percent) {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    public Markup {
        if (percent == null) {
            throw new IllegalArgumentException("Markup percent must not be null");
        }
        if (percent.signum() < 0 || percent.compareTo(HUNDRED) > 0) {
            throw new IllegalArgumentException(
                    "Markup percent must be between 0 and 100 but was " + percent);
        }
    }

    /** Returns {@code base × (1 + percent / 100)}, rounded HALF_UP to scale 2, in the base currency. */
    public Money applyTo(Money base) {
        if (base == null) {
            throw new IllegalArgumentException("Base price must not be null");
        }
        BigDecimal amount = base.amount()
                .multiply(HUNDRED.add(percent))
                .divide(HUNDRED, 2, RoundingMode.HALF_UP);
        return new Money(amount, base.currency());
    }
}
