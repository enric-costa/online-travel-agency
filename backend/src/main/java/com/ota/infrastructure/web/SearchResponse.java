package com.ota.infrastructure.web;

import com.ota.domain.AggregatedResult;
import java.util.List;

/**
 * Body of a successful search: the offers and one status per provider, in domain order.
 */
public record SearchResponse(List<OfferDto> offers, List<ProviderStatusDto> providers) {

    public static SearchResponse from(AggregatedResult result) {
        return new SearchResponse(
                result.itineraries().stream().map(OfferDto::from).toList(),
                result.outcomes().stream().map(ProviderStatusDto::from).toList());
    }
}
