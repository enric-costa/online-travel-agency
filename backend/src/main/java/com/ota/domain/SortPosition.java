package com.ota.domain;

import java.math.BigDecimal;

/** Sort position of an offer: final price, then itinerary id. Unique within a result set. */
public record SortPosition(BigDecimal price, String itineraryId) {

    public SortPosition {
        if (price == null) {
            throw new IllegalArgumentException("price must not be null");
        }
        if (price.signum() < 0) {
            throw new IllegalArgumentException("price must not be negative but was " + price);
        }
        if (itineraryId == null || itineraryId.isBlank()) {
            throw new IllegalArgumentException("itineraryId must not be blank");
        }
    }

    public static SortPosition of(PricedItinerary offer) {
        if (offer == null) {
            throw new IllegalArgumentException("offer must not be null");
        }
        return new SortPosition(offer.finalPrice().amount(), offer.itineraryId());
    }
}
