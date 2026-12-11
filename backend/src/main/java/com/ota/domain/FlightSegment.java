package com.ota.domain;

import java.time.Instant;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * One flight within a {@link ProviderOffer}. Carrier code and airport codes are trimmed and
 * upper-cased; times are instants, so always UTC.
 */
public record FlightSegment(
        String carrierCode,
        String carrierName,
        String flightNumber,
        String origin,
        String destination,
        Instant departure,
        Instant arrival) {

    private static final Pattern AIRPORT = Pattern.compile("[A-Z]{3}");

    public FlightSegment {
        carrierCode = normalised("carrierCode", carrierCode);
        requireText("carrierName", carrierName);
        requireText("flightNumber", flightNumber);
        origin = normalised("origin", origin);
        destination = normalised("destination", destination);
        requirePresent("departure", departure);
        requirePresent("arrival", arrival);
        requireAirport("origin", origin);
        requireAirport("destination", destination);
        if (!flightNumber.startsWith(carrierCode)) {
            throw new IllegalArgumentException("flightNumber '" + flightNumber
                    + "' must start with carrierCode '" + carrierCode + "'");
        }
    }

    private static String normalised(String field, String value) {
        requireText(field, value);
        return value.trim().toUpperCase(Locale.ROOT);
    }

    private static void requireText(String field, String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
    }

    private static void requirePresent(String field, Object value) {
        if (value == null) {
            throw new IllegalArgumentException(field + " must not be null");
        }
    }

    private static void requireAirport(String field, String value) {
        if (!AIRPORT.matcher(value).matches()) {
            throw new IllegalArgumentException(field + " must be 3 letters but was '" + value + "'");
        }
    }
}
