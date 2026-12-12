package com.ota.mock.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Raw provider settings bound from {@code MOCK_PROVIDER_ID}, {@code MOCK_FORMAT}, {@code MOCK_SEED},
 * {@code MOCK_START_DATE}, {@code MOCK_DAYS}, {@code MOCK_MIN_ITINERARIES_PER_DAY} and
 * {@code MOCK_MAX_ITINERARIES_PER_DAY}. The two volume settings are mandatory.
 * The optional fault settings are {@code MOCK_MIN_LATENCY_MS}, {@code MOCK_MAX_LATENCY_MS},
 * {@code MOCK_FAILURE_PERCENT} and {@code MOCK_FAULT_SEED}.
 * Values are kept as text; {@link MockConfiguration} validates them so startup fails with a clear message.
 */
@ConfigurationProperties("mock")
public record MockProperties(String providerId, String format, String seed, String startDate, String days,
                             String minItinerariesPerDay, String maxItinerariesPerDay,
                             String minLatencyMs, String maxLatencyMs, String failurePercent, String faultSeed) {
}
