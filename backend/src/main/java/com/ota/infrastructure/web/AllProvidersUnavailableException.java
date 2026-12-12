package com.ota.infrastructure.web;

import com.ota.domain.FlightSearch;
import com.ota.domain.ProviderOutcome;

import java.util.List;

/**
 * Raised by the controller when no provider could be searched. It carries the search and the
 * per-provider outcomes for the handler; it has no message so nothing derived from provider data
 * can leak into a response or a log line through it.
 */
class AllProvidersUnavailableException extends RuntimeException {

    private final transient FlightSearch search;
    private final transient List<ProviderOutcome> outcomes;

    AllProvidersUnavailableException(FlightSearch search, List<ProviderOutcome> outcomes) {
        super(null, null, false, false);
        this.search = search;
        this.outcomes = List.copyOf(outcomes);
    }

    FlightSearch search() {
        return search;
    }

    List<ProviderOutcome> outcomes() {
        return outcomes;
    }
}
