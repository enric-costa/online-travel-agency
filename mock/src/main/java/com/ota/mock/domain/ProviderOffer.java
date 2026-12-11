package com.ota.mock.domain;

import java.util.List;
import java.util.Objects;

/** What a provider returns for a date: one itinerary with its total price. */
public record ProviderOffer(ProviderId provider, String offerId, List<Segment> segments, Money price) {
    public ProviderOffer {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(offerId, "offerId");
        Objects.requireNonNull(price, "price");
        segments = List.copyOf(segments);
    }
}
