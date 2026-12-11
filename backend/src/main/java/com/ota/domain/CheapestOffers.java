package com.ota.domain;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Reduces offers to one per itinerary: the cheapest. Ties on amount go to the smaller
 * {@link ProviderId} (declaration order), and on a full tie the first offer seen stays.
 * The result keeps the order in which each itinerary first appeared. Currencies are not compared.
 */
public final class CheapestOffers {

    private static final Comparator<ProviderOffer> BETTER =
            Comparator.comparing((ProviderOffer offer) -> offer.price().amount())
                    .thenComparing(ProviderOffer::provider);

    private CheapestOffers() {
    }

    public static List<ProviderOffer> select(List<ProviderOffer> offers) {
        if (offers == null) {
            throw new IllegalArgumentException("offers must not be null");
        }
        if (offers.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("offers must not contain null");
        }
        Map<ItineraryKey, ProviderOffer> kept = new LinkedHashMap<>();
        offers.forEach(offer -> kept.merge(ItineraryKey.of(offer), offer,
                (incumbent, challenger) -> BETTER.compare(challenger, incumbent) < 0 ? challenger : incumbent));
        return List.copyOf(kept.values());
    }
}
