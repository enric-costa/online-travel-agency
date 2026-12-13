package com.ota.infrastructure.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ota.domain.AggregatedResult;
import com.ota.domain.FlightSearch;
import com.ota.domain.FlightSearcher;

/**
 * Delivery adapter for the flight search use case. Parameters are read as raw strings so
 * that {@link SearchRequestParser} reports every problem with the same error shape.
 * Spring MVC answers HEAD from the GET mapping and rejects other methods with 405.
 */
@RestController
class ItinerariesController {

    private final FlightSearcher flightSearcher;

    ItinerariesController(FlightSearcher flightSearcher) {
        this.flightSearcher = flightSearcher;
    }

    @GetMapping("/api/itineraries")
    SearchResponse search(
            @RequestParam(required = false) String origin,
            @RequestParam(required = false) String destination,
            @RequestParam(required = false) String date) {
        FlightSearch search = SearchRequestParser.parse(origin, destination, date);
        AggregatedResult result = flightSearcher.search(search);
        if (result.isTotalFailure()) {
            throw new AllProvidersUnavailableException(search, result.outcomes());
        }
        return SearchResponse.from(result);
    }
}
