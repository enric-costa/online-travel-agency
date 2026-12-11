package com.ota.domain;

import java.math.BigDecimal;

/**
 * The winning offer of one itinerary together with the pricing provenance: the provider's base
 * price, the markup percent applied and the final price shown to the customer.
 */
public record PricedItinerary(
        String itineraryId, ProviderOffer offer, Money basePrice, BigDecimal markupPercent, Money finalPrice) {

    public PricedItinerary {
        if (itineraryId == null || itineraryId.isBlank()) {
            throw new IllegalArgumentException("itineraryId must not be blank");
        }
        if (offer == null) {
            throw new IllegalArgumentException("offer must not be null");
        }
        if (basePrice == null) {
            throw new IllegalArgumentException("basePrice must not be null");
        }
        if (markupPercent == null) {
            throw new IllegalArgumentException("markupPercent must not be null");
        }
        if (finalPrice == null) {
            throw new IllegalArgumentException("finalPrice must not be null");
        }
        if (!basePrice.equals(offer.price())) {
            throw new IllegalArgumentException(
                    "basePrice " + basePrice + " must equal the offer price " + offer.price());
        }
    }

    /** Prices the offer with the markup. The itinerary id is the text form of the offer's key. */
    public static PricedItinerary of(ProviderOffer offer, Markup markup) {
        if (offer == null) {
            throw new IllegalArgumentException("offer must not be null");
        }
        if (markup == null) {
            throw new IllegalArgumentException("markup must not be null");
        }
        return new PricedItinerary(
                ItineraryKey.of(offer).asText(),
                offer,
                offer.price(),
                markup.percent(),
                markup.applyTo(offer.price()));
    }
}
