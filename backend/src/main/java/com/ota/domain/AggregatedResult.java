package com.ota.domain;

import java.util.List;
import java.util.Objects;

/**
 * The outcome of a search across all providers: the offers of the providers that answered,
 * and one outcome per configured provider.
 */
public record AggregatedResult(List<ProviderOffer> offers, List<ProviderOutcome> outcomes) {

    public AggregatedResult {
        offers = immutableCopy("offers", offers);
        outcomes = immutableCopy("outcomes", outcomes);
    }

    private static <T> List<T> immutableCopy(String field, List<T> values) {
        if (values == null || values.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException(field + " must not be null or contain null");
        }
        return List.copyOf(values);
    }
}
