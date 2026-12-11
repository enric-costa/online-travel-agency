package com.ota.infrastructure.web;

import com.ota.domain.PricedItinerary;
import com.ota.domain.ProviderOffer;
import java.util.List;

/**
 * The winning offer of one itinerary, with the final price shown to the customer.
 */
public record OfferDto(String provider, String offerId, String itineraryId, PriceDto price, List<SegmentDto> segments) {

    static OfferDto from(PricedItinerary itinerary) {
        ProviderOffer offer = itinerary.offer();
        return new OfferDto(
                offer.provider().name(),
                offer.offerId(),
                itinerary.itineraryId(),
                PriceDto.from(itinerary.finalPrice()),
                offer.segments().stream().map(SegmentDto::from).toList());
    }
}
