package com.ota.mock.domain;

import java.time.Instant;
import java.util.Objects;

/** One flight on a concrete date. The flight number includes the carrier code, e.g. "IB3201". */
public record Segment(String carrierCode, String carrierName, String flightNumber,
                      String origin, String destination,
                      Instant departure, Instant arrival) {
    public Segment {
        Objects.requireNonNull(carrierCode, "carrierCode");
        Objects.requireNonNull(carrierName, "carrierName");
        Objects.requireNonNull(flightNumber, "flightNumber");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(departure, "departure");
        Objects.requireNonNull(arrival, "arrival");
    }
}
