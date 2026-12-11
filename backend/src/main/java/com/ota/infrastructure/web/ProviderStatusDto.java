package com.ota.infrastructure.web;

import com.ota.domain.ProviderOutcome;

/**
 * What happened to one provider during a search.
 */
public record ProviderStatusDto(String provider, String status, long elapsedMs) {

    static ProviderStatusDto from(ProviderOutcome outcome) {
        return new ProviderStatusDto(
                outcome.provider().name(),
                outcome.status().name(),
                outcome.elapsed().toMillis());
    }
}
