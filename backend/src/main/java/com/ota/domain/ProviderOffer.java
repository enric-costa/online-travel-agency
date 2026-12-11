package com.ota.domain;

import java.util.List;

/**
 * One itinerary offered by one provider: ordered flight segments and a total price.
 */
public record ProviderOffer(ProviderId provider, String offerId, List<FlightSegment> segments, Money price) {

    public ProviderOffer {
        if (offerId == null || offerId.isBlank()) {
            throw new IllegalArgumentException("offer '" + offerId + "': offerId must not be blank");
        }
        if (provider == null) {
            throw new IllegalArgumentException("offer '" + offerId + "': provider must not be null");
        }
        if (price == null) {
            throw new IllegalArgumentException("offer '" + offerId + "': price must not be null");
        }
        if (segments == null || segments.isEmpty()) {
            throw new IllegalArgumentException("offer '" + offerId + "': segments must not be empty");
        }
        if (segments.stream().anyMatch(java.util.Objects::isNull)) {
            throw new IllegalArgumentException("offer '" + offerId + "': segments must not contain null");
        }
        segments = List.copyOf(segments);
    }
}
