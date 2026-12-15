package com.ota.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class MoneyTest {

    @Test
    void plusAddsAmountsOfTheSameCurrency() {
        Money sum = new Money(new BigDecimal("105.00"), "EUR").plus(new Money(new BigDecimal("45.00"), "EUR"));

        assertEquals(new Money(new BigDecimal("150.00"), "EUR"), sum);
    }

    @Test
    void plusRejectsDifferentCurrencies() {
        Money eur = new Money(new BigDecimal("1.00"), "EUR");
        Money usd = new Money(new BigDecimal("1.00"), "USD");

        assertThrows(IllegalArgumentException.class, () -> eur.plus(usd));
    }
}
