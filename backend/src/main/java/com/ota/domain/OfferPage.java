package com.ota.domain;

import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * One page of a result, in price then itinerary id order. {@code next} and {@code previous} are empty when
 * there is no such page. {@code total} is the number of offers that match the search and its filter across all
 * pages. It is only set on a first page, because counting costs a query that later pages need not repeat.
 */
public record OfferPage(List<ProviderOffer> offers, Optional<PageAnchor> next, Optional<PageAnchor> previous,
                        OptionalLong total) {

    public OfferPage {
        if (offers == null || next == null || previous == null || total == null) {
            throw new IllegalArgumentException("offers, next, previous and total must not be null");
        }
        offers = List.copyOf(offers);
    }
}
