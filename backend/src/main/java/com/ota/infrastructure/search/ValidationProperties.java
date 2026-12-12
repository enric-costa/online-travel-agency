package com.ota.infrastructure.search;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Itinerary validation settings ({@code validation.min-layover}, {@code validation.max-layover}).
 * Range validation happens in {@link SearchConfiguration} so that failures name the setting and the value.
 */
@ConfigurationProperties("validation")
public record ValidationProperties(
        @DefaultValue("PT30M") Duration minLayover,
        @DefaultValue("PT12H") Duration maxLayover) {
}
