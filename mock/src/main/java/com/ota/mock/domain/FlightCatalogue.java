package com.ota.mock.domain;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** The Catalogue Window, the airports and the dated itineraries generated from a seed. */
public record FlightCatalogue(CatalogueWindow window, List<String> airports,
                              List<CatalogueItinerary> itineraries) {
    public FlightCatalogue {
        Objects.requireNonNull(window, "window");
        airports = List.copyOf(airports);
        itineraries = List.copyOf(itineraries);
    }

    /** Number of distinct segments departing on {@code date} (UTC) across all itineraries. */
    public int flightCountOn(LocalDate date) {
        Set<Segment> distinct = itineraries.stream()
                .flatMap(itinerary -> itinerary.segments().stream())
                .filter(segment -> segment.departure().atZone(ZoneOffset.UTC).toLocalDate().equals(date))
                .collect(Collectors.toSet());
        return distinct.size();
    }
}
