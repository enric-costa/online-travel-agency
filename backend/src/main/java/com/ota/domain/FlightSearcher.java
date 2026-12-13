package com.ota.domain;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Port of the flight search use case. The delivery layer depends on this interface, so the live
 * aggregation in {@link SearchFlights} can be decorated, for example with a result cache.
 */
public interface FlightSearcher {

    AggregatedResult search(FlightSearch search);

    /**
     * Runs the search and sends its priced offers to the writer, one intake per Provider. It does not call
     * {@link ResultSetWriter#complete} or {@link ResultSetWriter#abort}; the caller owns that. This default
     * runs {@link #search} and writes its result, for searchers that do not stream; {@link SearchFlights}
     * overrides it with the streaming engine.
     *
     * @return one outcome per configured Provider
     */
    default List<ProviderOutcome> searchInto(FlightSearch search, ResultSetWriter writer) {
        AggregatedResult result = search(search);
        Map<ProviderId, StoredOfferIntake> intakes = new EnumMap<>(ProviderId.class);
        result.outcomes().forEach(outcome -> intakes.put(outcome.provider(), writer.open(outcome.provider())));
        result.itineraries().forEach(offer -> intakes
                .computeIfAbsent(offer.offer().provider(), writer::open)
                .accept(offer));
        // The aggregated offers only come from Providers that answered, so every intake is committed.
        intakes.values().forEach(StoredOfferIntake::commit);
        return result.outcomes();
    }
}
