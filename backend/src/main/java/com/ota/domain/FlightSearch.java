package com.ota.domain;

import java.time.LocalDate;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A request for flights from an origin to a destination on a departure date.
 */
public record FlightSearch(String origin, String destination, LocalDate date) {

    private static final Pattern AIRPORT = Pattern.compile("[A-Za-z]{3}");

    public FlightSearch {
        origin = airport("origin", origin);
        destination = airport("destination", destination);
        if (date == null) {
            throw new IllegalArgumentException("date must not be null");
        }
    }

    private static String airport(String field, String value) {
        if (value == null || !AIRPORT.matcher(value).matches()) {
            throw new IllegalArgumentException(field + " must be 3 letters but was '" + value + "'");
        }
        return value.toUpperCase(Locale.ROOT);
    }
}
