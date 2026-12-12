package com.ota.domain;

import java.util.List;
import java.util.Objects;

/**
 * The outcome of a search across all providers: the priced cheapest itineraries of the providers that answered,
 * and one outcome per configured provider.
 */
public record AggregatedResult(List<PricedItinerary> itineraries, List<ProviderOutcome> outcomes) {

    public AggregatedResult {
        itineraries = immutableCopy("itineraries", itineraries);
        outcomes = immutableCopy("outcomes", outcomes);
    }

    /** True when no provider answered: every outcome is FAILED or TIMED_OUT. */
    public boolean isTotalFailure() {
        return outcomes.stream().noneMatch(outcome -> outcome.status() == ProviderOutcome.Status.SUCCESS);
    }

    private static <T> List<T> immutableCopy(String field, List<T> values) {
        if (values == null || values.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException(field + " must not be null or contain null");
        }
        return List.copyOf(values);
    }
}
