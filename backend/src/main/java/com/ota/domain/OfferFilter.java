package com.ota.domain;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Optional narrowing of a stored result set: a maximum final price and a set of carrier codes.
 * An offer matches when its final price is at most the maximum (when present) and at least one of
 * its segments is flown by a carrier in the set (when not empty). Carrier codes are upper-cased
 * and kept in a sorted immutable set; the maximum price is rescaled to two decimals, so
 * {@code 200} and {@code 200.00} give equal filters.
 */
public record OfferFilter(Optional<BigDecimal> maxPrice, Set<String> carriers) {

    public static final OfferFilter NONE = new OfferFilter(Optional.empty(), Set.of());

    public OfferFilter {
        if (maxPrice == null) {
            throw new IllegalArgumentException("maxPrice must not be null");
        }
        if (carriers == null || carriers.stream().anyMatch(c -> c == null || c.isBlank())) {
            throw new IllegalArgumentException("carriers must not be null or contain blank codes");
        }
        maxPrice = maxPrice.map(OfferFilter::normalisedMaxPrice);
        carriers = Collections.unmodifiableSortedSet(carriers.stream()
                .map(c -> c.trim().toUpperCase(Locale.ROOT))
                .collect(Collectors.toCollection(TreeSet::new)));
    }

    public boolean matches(PricedItinerary offer) {
        return withinMaxPrice(offer) && flownByAnyCarrier(offer);
    }

    public boolean isEmpty() {
        return maxPrice.isEmpty() && carriers.isEmpty();
    }

    private boolean withinMaxPrice(PricedItinerary offer) {
        return maxPrice.map(max -> offer.finalPrice().amount().compareTo(max) <= 0).orElse(true);
    }

    private boolean flownByAnyCarrier(PricedItinerary offer) {
        return carriers.isEmpty()
                || offer.offer().segments().stream().anyMatch(s -> carriers.contains(s.carrierCode()));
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
