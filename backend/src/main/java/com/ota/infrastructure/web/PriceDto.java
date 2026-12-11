package com.ota.infrastructure.web;

import java.math.BigDecimal;

import com.ota.domain.Money;

/**
 * Price of an offer. The currency is copied unchanged from the domain; no currency logic lives
 * here.
 */
public record PriceDto(BigDecimal amount, String currency) {

    static PriceDto from(Money money) {
        return new PriceDto(money.amount(), money.currency());
    }
}
