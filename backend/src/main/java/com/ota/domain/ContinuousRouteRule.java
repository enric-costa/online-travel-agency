package com.ota.domain;

import java.util.List;

/** Drops offers where a segment does not leave from the airport where the previous one landed. */
public final class ContinuousRouteRule implements BusinessRule {

    @Override
    public List<ProviderOffer> apply(List<ProviderOffer> offers) {
        return offers.stream()
                .filter(offer -> !Connections.any(offer, (first, second) -> !first.destination().equals(second.origin())))
                .toList();
    }
}
