package com.ota.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** A result set to store: its key, the priced offers, the provider outcomes, and its creation and expiry instants. */
public record ResultSet(
        SearchKey key,
        List<PricedItinerary> offers,
        List<ProviderOutcome> outcomes,
        Instant createdAt,
        Instant expiresAt) {

    public ResultSet {
        if (key == null || createdAt == null || expiresAt == null) {
            throw new IllegalArgumentException("key, createdAt and expiresAt must not be null");
        }
        offers = immutableCopy("offers", offers);
        outcomes = immutableCopy("outcomes", outcomes);
    }

    /** True when at least one provider succeeded and at least one did not. */
    public boolean isPartial() {
        return isPartial(outcomes);
    }

    /** Builds the set for an aggregation that is not a total failure, expiring by its completeness. */
    public static ResultSet of(SearchKey key, AggregatedResult result, Instant createdAt, ResultTtl ttl) {
        if (result.isTotalFailure()) {
            throw new IllegalArgumentException("a total failure must not be stored");
        }
        return new ResultSet(
                key,
                result.itineraries(),
                result.outcomes(),
                createdAt,
                ttl.expiresAt(createdAt, isPartial(result.outcomes())));
    }

    private static boolean isPartial(List<ProviderOutcome> outcomes) {
        boolean anySuccess = outcomes.stream().anyMatch(o -> o.status() == ProviderOutcome.Status.SUCCESS);
        boolean anyNotSuccess = outcomes.stream().anyMatch(o -> o.status() != ProviderOutcome.Status.SUCCESS);
        return anySuccess && anyNotSuccess;
    }

    private static <T> List<T> immutableCopy(String field, List<T> values) {
        if (values == null || values.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException(field + " must not be null or contain null");
        }
        return List.copyOf(values);
    }
}
