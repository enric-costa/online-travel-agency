package com.ota.infrastructure.provider;

import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;

/**
 * Declarative HTTP client for the provider search endpoint. Spring generates the implementation
 * (one proxy per provider, each with its own base URL).
 */
public interface ProviderHttpApi {

    /**
     * @param date ISO-8601 date, for example {@code 2026-01-03}
     * @return the raw response body, left to the provider's payload parser
     */
    @GetExchange("/itineraries")
    String itineraries(@RequestParam String origin,
                       @RequestParam String destination,
                       @RequestParam String date);
}
