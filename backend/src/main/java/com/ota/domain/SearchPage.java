package com.ota.domain;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * One page of an answer. next and previous are empty when there is no such page. {@code total} is the
 * number of offers that match the search and its filters across all pages. It is only set on a first
 * page, because counting a filtered set costs a query that later pages do not need to repeat.
 */
public record SearchPage(
        List<PricedItinerary> offers,
        List<ProviderOutcome> outcomes,
        Optional<PageAnchor> next,
        Optional<PageAnchor> previous,
        boolean stale,
        OptionalLong total) {

    /** A page without a total. */
    public SearchPage(
            List<PricedItinerary> offers,
            List<ProviderOutcome> outcomes,
            Optional<PageAnchor> next,
            Optional<PageAnchor> previous,
            boolean stale) {
        this(offers, outcomes, next, previous, stale, OptionalLong.empty());
    }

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
        if (total == null || (total.isPresent() && total.getAsLong() < 0)) {
            throw new IllegalArgumentException("total must not be null or negative");
        }
    }

    /** The same page with the total number of matching offers. */
    public SearchPage withTotal(long total) {
        return new SearchPage(offers, outcomes, next, previous, stale, OptionalLong.of(total));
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
