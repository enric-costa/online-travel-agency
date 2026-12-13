package com.ota.domain;

import java.util.List;
import java.util.Objects;

/** Offers read from a stored set in ascending order, and whether more exist in the direction read. */
public record StoredPage(List<PricedItinerary> offers, boolean hasMore) {

    public StoredPage {
        if (offers == null || offers.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("offers must not be null or contain null");
        }
        offers = List.copyOf(offers);
    }
}
