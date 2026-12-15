package com.ota.domain;

import java.math.BigDecimal;
import java.util.regex.Pattern;

/**
 * A non-negative price with scale 2 and an ISO-4217 style currency code (three upper-case letters).
 */
public record Money(BigDecimal amount, String currency) {

    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");

    public Money {
        if (amount == null) {
            throw new IllegalArgumentException("Money amount must not be null");
        }
        if (amount.signum() < 0) {
            throw new IllegalArgumentException("Money amount must not be negative but was " + amount);
        }
        try {
            amount = amount.setScale(2);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException(
                    "Money amount must have at most 2 decimals but was " + amount, e);
        }
        if (currency == null || !CURRENCY.matcher(currency).matches()) {
            throw new IllegalArgumentException(
                    "Money currency must be 3 upper-case letters but was '" + currency + "'");
        }
    }

    /** Adds two amounts of the same currency. */
    public Money plus(Money other) {
        if (other == null) {
            throw new IllegalArgumentException("Money to add must not be null");
        }
        if (!currency.equals(other.currency)) {
            throw new IllegalArgumentException(
                    "Cannot add money in " + other.currency + " to money in " + currency);
        }
        return new Money(amount.add(other.amount), currency);
    }
}
