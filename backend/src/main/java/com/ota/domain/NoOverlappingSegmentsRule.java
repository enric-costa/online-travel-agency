package com.ota.domain;

import java.util.List;

/** Drops offers where a segment departs before the previous one has arrived (negative layover). */
public final class NoOverlappingSegmentsRule implements BusinessRule {

    @Override
    public List<ProviderOffer> apply(List<ProviderOffer> offers) {
        return offers.stream()
                .filter(offer -> !Connections.any(offer, (first, second) -> Connections.layover(first, second).isNegative()))
                .toList();
    }
}
