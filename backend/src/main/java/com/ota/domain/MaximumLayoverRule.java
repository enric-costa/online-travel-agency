package com.ota.domain;

import java.time.Duration;
import java.util.List;

/** Drops offers with a layover longer than the maximum. A layover equal to it is kept. */
public final class MaximumLayoverRule implements BusinessRule {

    private final Duration max;

    public MaximumLayoverRule(Duration max) {
        if (max == null || max.isNegative() || max.isZero()) {
            throw new IllegalArgumentException("max layover must be positive but was " + max);
        }
        this.max = max;
    }

    @Override
    public List<ProviderOffer> apply(List<ProviderOffer> offers) {
        return offers.stream()
                .filter(offer -> !Connections.any(offer, (first, second) -> Connections.layover(first, second).compareTo(max) > 0))
                .toList();
    }
}
