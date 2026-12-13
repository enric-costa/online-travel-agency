package com.ota.domain;

import java.time.LocalDate;
import java.util.Locale;

/**
 * Identity of a search for result reuse: departure date, origin and destination. Origin and
 * destination are normalised to upper case, so keys differing only in letter case are equal.
 */
public record SearchKey(LocalDate date, String origin, String destination) {

    public SearchKey {
        if (date == null) {
            throw new IllegalArgumentException("date must not be null");
        }
        origin = upperCase("origin", origin);
        destination = upperCase("destination", destination);
    }

    public static SearchKey of(FlightSearch search) {
        return new SearchKey(search.date(), search.origin(), search.destination());
    }

    private static String upperCase(String field, String value) {
        if (value == null) {
            throw new IllegalArgumentException(field + " must not be null");
        }
        return value.toUpperCase(Locale.ROOT);
    }
}
