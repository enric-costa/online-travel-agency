package com.ota.domain;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Optional narrowing of the offers of a search: a maximum price and a set of carrier codes. An offer matches
 * when its price is at most the maximum (when present) and at least one of its segments is flown by a carrier
 * in the set (when not empty). The price compared is the one the offer carries, which after the business rules
 * is the one shown to the user. Carrier codes are upper-cased, so {@code ib} and {@code IB} are the same. The
 * maximum price is rescaled to two decimals, so {@code 250} and {@code 250.00} give equal filters.
 */
public record OfferFilter(Optional<BigDecimal> maxPrice, Set<String> carriers) {

    public static final OfferFilter NONE = new OfferFilter(Optional.empty(), Set.of());

    public OfferFilter {
        if (maxPrice == null) {
            throw new IllegalArgumentException("maxPrice must not be null");
        }
        maxPrice = maxPrice.map(OfferFilter::normalisedMaxPrice);
        if (carriers == null || carriers.stream().anyMatch(code -> code == null || code.isBlank())) {
            throw new IllegalArgumentException("carriers must not be null or contain blank codes");
        }
        carriers = Collections.unmodifiableSortedSet(carriers.stream()
                .map(code -> code.trim().toUpperCase(Locale.ROOT))
                .collect(Collectors.toCollection(TreeSet::new)));
    }

    private static BigDecimal normalisedMaxPrice(BigDecimal value) {
        if (value.signum() < 0) {
            throw new IllegalArgumentException("maxPrice must not be negative but was " + value);
        }
        try {
            return value.setScale(2);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("maxPrice must have at most 2 decimals but was " + value, e);
        }
    }
}
