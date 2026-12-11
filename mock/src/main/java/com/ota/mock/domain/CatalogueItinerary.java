package com.ota.mock.domain;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * An itinerary in the catalogue. A provider offers it exactly when {@code priceByProvider}
 * has an entry for it.
 */
public record CatalogueItinerary(String itineraryId, List<Segment> segments,
                                 Map<ProviderId, Money> priceByProvider, Defect defect) {
    public CatalogueItinerary {
        Objects.requireNonNull(itineraryId, "itineraryId");
        Objects.requireNonNull(defect, "defect");
        segments = List.copyOf(segments);
        // EnumMap keeps iteration in enum order, so output never depends on hashing.
        priceByProvider = priceByProvider.isEmpty()
                ? new EnumMap<>(ProviderId.class)
                : new EnumMap<>(priceByProvider);
    }

    /** The UTC date of the first segment's departure. */
    public LocalDate departureDate() {
        return segments.getFirst().departure().atZone(ZoneOffset.UTC).toLocalDate();
    }
}
