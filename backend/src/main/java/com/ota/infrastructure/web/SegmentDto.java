package com.ota.infrastructure.web;

import com.ota.domain.FlightSegment;
import java.time.Instant;

/**
 * One flight within an offer. Times are instants, rendered as ISO-8601 UTC.
 */
public record SegmentDto(
        String carrierCode,
        String carrierName,
        String flightNumber,
        String origin,
        String destination,
        Instant departure,
        Instant arrival) {

    static SegmentDto from(FlightSegment segment) {
        return new SegmentDto(
                segment.carrierCode(),
                segment.carrierName(),
                segment.flightNumber(),
                segment.origin(),
                segment.destination(),
                segment.departure(),
                segment.arrival());
    }
}
