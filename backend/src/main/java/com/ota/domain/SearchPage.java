package com.ota.domain;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** One page of an answer. next and previous are empty when there is no such page. */
public record SearchPage(
        List<PricedItinerary> offers,
        List<ProviderOutcome> outcomes,
        Optional<PageAnchor> next,
        Optional<PageAnchor> previous,
        boolean stale) {

    /** A page that is not served from a stale set. */
    public SearchPage(
            List<PricedItinerary> offers,
            List<ProviderOutcome> outcomes,
            Optional<PageAnchor> next,
            Optional<PageAnchor> previous) {
        this(offers, outcomes, next, previous, false);
    }

    public SearchPage {
        offers = immutableCopy("offers", offers);
        outcomes = immutableCopy("outcomes", outcomes);
        if (next == null || previous == null) {
            throw new IllegalArgumentException("next and previous must not be null");
        }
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
