package com.ota.infrastructure.web;

import java.math.BigDecimal;
import java.util.List;

/**
 * Body of a successful search: the offers of one page, one status per provider, and the paging information.
 * The cursor fields are always present, null when absent.
 */
public record SearchResponse(List<Offer> offers, List<ProviderStatus> providers, PageInfo page) {

    /** One itinerary offer as shown to the client. */
    public record Offer(String provider, String offerId, String itineraryId, Price price, List<Segment> segments) {
    }

    /** Final price of an offer. */
    public record Price(BigDecimal amount, String currency) {
    }

    /** One flight of an itinerary; times are ISO-8601 instants. */
    public record Segment(String carrierCode, String carrierName, String flightNumber, String origin,
                          String destination, String departure, String arrival) {
    }

    /** Outcome of one provider call: SUCCESS, FAILED or TIMED_OUT. */
    public record ProviderStatus(String provider, String status) {
    }

    /** Size of the page, the opaque cursors to its neighbours, and whether the page is stale. */
    public record PageInfo(int size, String nextCursor, String previousCursor, boolean stale, Long total) {
    }
}
