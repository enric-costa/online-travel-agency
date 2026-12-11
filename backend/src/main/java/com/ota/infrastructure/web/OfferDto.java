package com.ota.infrastructure.web;

import com.ota.domain.ProviderOffer;
import java.util.List;

/**
 * One itinerary offered by one provider.
 */
public record OfferDto(String provider, String offerId, PriceDto price, List<SegmentDto> segments) {

    static OfferDto from(ProviderOffer offer) {
        return new OfferDto(
                offer.provider().name(),
                offer.offerId(),
                PriceDto.from(offer.price()),
                offer.segments().stream().map(SegmentDto::from).toList());
    }
}
