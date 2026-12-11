package com.ota.domain;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Deterministic identity of an itinerary, built only from the ordered key fields of its segments:
 * carrier code, flight number, origin, destination and departure instant. Carrier name, arrival,
 * price, provider and offer id are deliberately left out, so the same itinerary sold by several
 * providers gets equal keys.
 */
public record ItineraryKey(List<SegmentKey> segments) {

    private static final String SEGMENT_DELIMITER = ">";
    private static final String FIELD_DELIMITER = "|";

    public ItineraryKey {
        if (segments == null || segments.isEmpty()) {
            throw new IllegalArgumentException("segments must not be empty");
        }
        if (segments.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("segments must not contain null");
        }
        segments = List.copyOf(segments);
    }

    /** Builds the key of an offer. Departure instants are compared as points in time. */
    public static ItineraryKey of(ProviderOffer offer) {
        if (offer == null) {
            throw new IllegalArgumentException("offer must not be null");
        }
        return new ItineraryKey(offer.segments().stream().map(SegmentKey::from).toList());
    }

    /**
     * Stable text form, identical for equal keys and different for different keys. Fields are joined
     * with {@code |} and segments with {@code >}; those characters and {@code %} are percent-encoded
     * inside each field so the text can be decoded unambiguously.
     */
    public String asText() {
        return segments.stream().map(SegmentKey::asText).collect(Collectors.joining(SEGMENT_DELIMITER));
    }

    /** Key fields of one segment. Text fields are trimmed and upper-cased. */
    private record SegmentKey(
            String carrierCode, String flightNumber, String origin, String destination, Instant departure) {

        SegmentKey {
            carrierCode = normalised(carrierCode);
            flightNumber = normalised(flightNumber);
            origin = normalised(origin);
            destination = normalised(destination);
            if (departure == null) {
                throw new IllegalArgumentException("departure must not be null");
            }
        }

        static SegmentKey from(FlightSegment segment) {
            return new SegmentKey(
                    segment.carrierCode(),
                    segment.flightNumber(),
                    segment.origin(),
                    segment.destination(),
                    segment.departure());
        }

        String asText() {
            return Stream.of(carrierCode, flightNumber, origin, destination, departure.toString())
                    .map(SegmentKey::escaped)
                    .collect(Collectors.joining(FIELD_DELIMITER));
        }

        private static String normalised(String value) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("segment key fields must not be blank");
            }
            return value.trim().toUpperCase(Locale.ROOT);
        }

        private static String escaped(String value) {
            return value.replace("%", "%25").replace("|", "%7C").replace(">", "%3E");
        }
    }
}
