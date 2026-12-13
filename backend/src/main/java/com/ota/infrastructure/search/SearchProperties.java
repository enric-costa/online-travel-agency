package com.ota.infrastructure.search;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Search settings ({@code search.provider-timeout}, {@code search.max-in-memory-offers}). Validation happens in
 * {@link SearchConfiguration} so that failures name the setting.
 */
@ConfigurationProperties("search")
public record SearchProperties(@DefaultValue("PT6S") Duration providerTimeout,
                               @DefaultValue("500000") long maxInMemoryOffers) {
}
