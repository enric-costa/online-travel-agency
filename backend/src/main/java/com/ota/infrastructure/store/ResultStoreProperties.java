package com.ota.infrastructure.store;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Result store settings ({@code result-store.*}). Validation happens in {@link ResultStoreConfiguration}
 * so that failures name the setting.
 */
@ConfigurationProperties("result-store")
public record ResultStoreProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("PT5M") Duration completeTtl,
        @DefaultValue("PT30S") Duration partialTtl,
        @DefaultValue("25") Integer pageSize,
        @DefaultValue("dev-only-change-me-cursor-secret") String cursorSecret,
        @DefaultValue("PT1M") Duration cleanupInterval,
        @DefaultValue("PT10M") Duration staleWindow,
        @DefaultValue("PT15S") Duration singleFlightWait,
        @DefaultValue("1000") Integer chunkSize,
        @DefaultValue Database database) {

    /** Connection settings of the Postgres database. */
    public record Database(
            @DefaultValue("jdbc:postgresql://localhost:5432/ota?reWriteBatchedInserts=true") String url,
            @DefaultValue("ota") String username,
            @DefaultValue("ota") String password,
            @DefaultValue("10") Integer poolSize) {
    }
}
