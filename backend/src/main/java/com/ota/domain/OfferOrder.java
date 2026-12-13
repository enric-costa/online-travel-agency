package com.ota.domain;

import java.util.Comparator;
import java.util.List;

/**
 * Order of offers in a result: final price ascending, then itinerary id ascending. The id comparison is
 * {@code String.compareTo}, which for the ASCII ids equals the byte order of the store.
 */
public final class OfferOrder {

    public static final Comparator<PricedItinerary> BY_PRICE_THEN_ID = Comparator
            .comparing((PricedItinerary offer) -> offer.finalPrice().amount())
            .thenComparing(PricedItinerary::itineraryId);

    private OfferOrder() {
    }

    /** The first {@code limit} offers in {@link #BY_PRICE_THEN_ID} order. */
    public static List<PricedItinerary> firstOf(List<PricedItinerary> offers, int limit) {
        if (limit < 0) {
            throw new IllegalArgumentException("limit must not be negative but was " + limit);
        }
        return offers.stream().sorted(BY_PRICE_THEN_ID).limit(limit).toList();
    }
}
