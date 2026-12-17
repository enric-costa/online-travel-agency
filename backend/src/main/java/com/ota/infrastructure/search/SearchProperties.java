package com.ota.infrastructure.search;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Search settings: {@code search.provider-timeout}, {@code search.page-size} (offers per page) and
 * {@code search.cursor-secret} (key that signs the pagination cursors; the default is for development only and
 * must be replaced in production, and changing it invalidates the open cursors).
 */
@ConfigurationProperties("search")
public record SearchProperties(@DefaultValue("PT6S") Duration providerTimeout,
                               @DefaultValue("25") int pageSize,
                               @DefaultValue("dev-only-change-me-cursor-secret") String cursorSecret) {
}
