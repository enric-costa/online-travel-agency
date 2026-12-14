package com.ota.domain;


/**
 * Port of the flight search use case. The delivery layer depends on this interface, so the live
 * aggregation in {@link SearchFlights} can be decorated, for example with a result cache.
 */
public interface FlightSearcher {

    AggregatedResult search(FlightSearch search);
}
