package com.ota.domain;

import java.util.List;

/** Drops offers with a segment that lands at the airport it leaves from. */
public final class DifferentAirportsRule implements BusinessRule {

    @Override
    public List<ProviderOffer> apply(List<ProviderOffer> offers) {
        return offers.stream()
                .filter(offer -> offer.segments().stream()
                        .noneMatch(segment -> segment.origin().equals(segment.destination())))
                .toList();
    }
}
