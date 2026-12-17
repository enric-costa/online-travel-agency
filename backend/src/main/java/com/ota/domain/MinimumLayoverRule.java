package com.ota.domain;

import java.time.Duration;
import java.util.List;

/** Drops offers with a layover that is zero or positive and shorter than the minimum. A layover equal to it is kept. */
public final class MinimumLayoverRule implements BusinessRule {

    private final Duration min;

    public MinimumLayoverRule(Duration min) {
        if (min == null || min.isNegative()) {
            throw new IllegalArgumentException("min layover must not be null or negative but was " + min);
        }
        this.min = min;
    }

    @Override
    public List<ProviderOffer> apply(List<ProviderOffer> offers) {
        return offers.stream()
                .filter(offer -> !Connections.any(offer, this::tooShort))
                .toList();
    }

    private boolean tooShort(FlightSegment first, FlightSegment second) {
        Duration layover = Connections.layover(first, second);
        return !layover.isNegative() && layover.compareTo(min) < 0;
    }
}
