package com.ota.infrastructure.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ota.domain.FlightSearch;
import com.ota.domain.PageAnchor;
import com.ota.domain.PagedFlightSearcher;
import com.ota.domain.SearchKey;
import com.ota.domain.SearchPage;

/**
 * Delivery adapter for the flight search use case. Parameters are read as raw strings so
 * that {@link SearchRequestParser} reports every problem with the same error shape.
 * Without a cursor it answers the first page; with one, the page the cursor points to.
 * Spring MVC answers HEAD from the GET mapping and rejects other methods with 405.
 */
@RestController
class ItinerariesController {

    private final PagedFlightSearcher flightSearcher;
    private final CursorCodec cursorCodec;

    ItinerariesController(PagedFlightSearcher flightSearcher, CursorCodec cursorCodec) {
        this.flightSearcher = flightSearcher;
        this.cursorCodec = cursorCodec;
    }

    @GetMapping("/api/itineraries")
    SearchResponse search(
            @RequestParam(required = false) String origin,
            @RequestParam(required = false) String destination,
            @RequestParam(required = false) String date,
            @RequestParam(required = false) String cursor) {
        FlightSearch search = SearchRequestParser.parse(origin, destination, date);
        if (cursor == null) {
            SearchPage first = flightSearcher.firstPage(search);
            if (first.isTotalFailure()) {
                throw new AllProvidersUnavailableException(search, first.outcomes());
            }
            return SearchResponse.from(first, cursorCodec);
        }
        PageAnchor anchor = cursorCodec.decode(cursor);
        if (!anchor.key().equals(SearchKey.of(search))) {
            throw new InvalidCursorException("The cursor belongs to another search");
        }
        return SearchResponse.from(flightSearcher.page(search, anchor), cursorCodec);
    }
}
