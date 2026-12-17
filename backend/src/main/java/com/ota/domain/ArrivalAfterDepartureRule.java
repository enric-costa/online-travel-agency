package com.ota.domain;

import java.util.List;

/** Drops offers with a segment that does not arrive strictly after it departs. */
public final class ArrivalAfterDepartureRule implements BusinessRule {

    @Override
    public List<ProviderOffer> apply(List<ProviderOffer> offers) {
        return offers.stream()
                .filter(offer -> offer.segments().stream()
                        .allMatch(segment -> segment.arrival().isAfter(segment.departure())))
                .toList();
    }
}
