package com.ota.mock.domain;

import java.time.LocalDate;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * A search request where every component is optional. An absent component does not filter.
 * Airport codes are upper-cased so matching is case-insensitive.
 */
public record SearchCriteria(Optional<String> origin, Optional<String> destination, Optional<LocalDate> date) {
    public SearchCriteria {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(date, "date");
        origin = origin.map(code -> code.toUpperCase(Locale.ROOT));
        destination = destination.map(code -> code.toUpperCase(Locale.ROOT));
    }

    /** Criteria with no filters: matches every itinerary in the window. */
    public static SearchCriteria any() {
        return new SearchCriteria(Optional.empty(), Optional.empty(), Optional.empty());
    }
}
