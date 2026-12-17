package com.ota.infrastructure.web;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ota.domain.FlightSearch;
import com.ota.domain.FlightSegment;
import com.ota.domain.ItineraryKey;
import com.ota.domain.OfferFilter;
import com.ota.domain.OfferPage;
import com.ota.domain.PageAnchor;
import com.ota.domain.PageRequest;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.SearchFlightsUseCase;
import com.ota.infrastructure.search.SearchProperties;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Delivery adapter for the flight search use case. It passes the request to {@link SearchFlightsUseCase}
 * and maps the offers of the page to the response. Without a cursor it answers the first page. With one, it
 * answers the page the cursor points to, as long as the cursor belongs to the same search and filter.
 * There is no input validation yet.
 */
@RestController
class ItinerariesController {

    private final SearchFlightsUseCase searchFlights;
    private final CursorCodec cursorCodec;
    private final int pageSize;

    ItinerariesController(SearchFlightsUseCase searchFlights, CursorCodec cursorCodec, SearchProperties properties) {
        this.searchFlights = searchFlights;
        this.cursorCodec = cursorCodec;
        this.pageSize = properties.pageSize();
    }

    @GetMapping("/api/itineraries")
    SearchResponse search(
            @RequestParam(required = false) String origin,
            @RequestParam(required = false) String destination,
            @RequestParam(required = false) String date,
            @RequestParam(required = false) String maxPrice,
            @RequestParam(required = false) String cursor,
            HttpServletRequest request) {
        FlightSearch search = new FlightSearch(origin, destination, LocalDate.parse(date));
        OfferFilter filter = filterOf(maxPrice, request);
        OfferPage page = searchFlights.search(search, filter, pageRequestOf(cursor, search, filter));

        List<SearchResponse.Offer> offers = page.offers().stream().map(ItinerariesController::toOffer).toList();
        // The use case fails as a whole when a provider fails, so every provider that got here answered.
        List<SearchResponse.ProviderStatus> providers = Arrays.stream(ProviderId.values())
                .map(id -> new SearchResponse.ProviderStatus(id.name(), "SUCCESS"))
                .toList();
        return new SearchResponse(offers, providers, new SearchResponse.PageInfo(
                offers.size(),
                encode(page.next(), search, filter),
                encode(page.previous(), search, filter),
                false,
                page.total().isPresent() ? page.total().getAsLong() : null));
    }

    /** The first page without a cursor. With one, the page it points to, if it belongs to this search and filter. */
    private PageRequest pageRequestOf(String cursor, FlightSearch search, OfferFilter filter) {
        if (cursor == null) {
            return PageRequest.first(pageSize);
        }
        CursorCodec.Cursor decoded = cursorCodec.decode(cursor);
        // Checked before the store is read. The messages name neither the cursor nor the filter values.
        if (!decoded.search().equals(search)) {
            throw new InvalidCursorException("The cursor belongs to another search");
        }
        if (!decoded.filter().equals(filter)) {
            throw new InvalidCursorException("The cursor belongs to another filter");
        }
        return PageRequest.at(decoded.anchor(), pageSize);
    }

    private String encode(Optional<PageAnchor> anchor, FlightSearch search, OfferFilter filter) {
        return anchor.map(a -> cursorCodec.encode(a, search, filter)).orElse(null);
    }

    /** Reads the carriers from the request: a List binding turns "carrier=" into an empty list, hiding a blank value. */
    private static OfferFilter filterOf(String maxPrice, HttpServletRequest request) {
        String[] carriers = request.getParameterValues("carrier");
        return new OfferFilter(
                Optional.ofNullable(maxPrice).map(BigDecimal::new),
                carriers == null ? Set.of() : Set.copyOf(Arrays.asList(carriers)));
    }

    private static SearchResponse.Offer toOffer(ProviderOffer offer) {
        return new SearchResponse.Offer(
                offer.provider().name(),
                offer.offerId(),
                ItineraryKey.of(offer).asText(),
                new SearchResponse.Price(offer.price().amount(), offer.price().currency()),
                offer.segments().stream().map(ItinerariesController::toSegment).toList());
    }

    private static SearchResponse.Segment toSegment(FlightSegment segment) {
        return new SearchResponse.Segment(segment.carrierCode(), segment.carrierName(), segment.flightNumber(),
                segment.origin(), segment.destination(),
                segment.departure().toString(), segment.arrival().toString());
    }
}
