package com.ota.domain;

import java.math.BigDecimal;

/**
 * Position of an offer in the order of a result: price ascending, then itinerary id ascending. The itinerary
 * id is unique within a search because deduplication leaves one offer per itinerary, so the pair is unique.
 * The id comparison is the byte order of the ASCII id, which is {@code String.compareTo}.
 */
public record SortPosition(BigDecimal price, String itineraryId) {

    public SortPosition {
        if (price == null || price.signum() < 0) {
            throw new IllegalArgumentException("price must not be null or negative but was " + price);
        }
        if (itineraryId == null || itineraryId.isBlank()) {
            throw new IllegalArgumentException("itineraryId must not be blank");
        }
    }
}
