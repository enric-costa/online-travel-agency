package com.ota.infrastructure.cache;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Settings of the search cache in Postgres ({@code cache.*}). */
@ConfigurationProperties("cache")
public record CacheProperties(@DefaultValue("PT5M") Duration ttl, @DefaultValue Database database) {

    /** Connection settings of the Postgres database. */
    public record Database(
            @DefaultValue("jdbc:postgresql://localhost:5432/ota") String url,
            @DefaultValue("ota") String username,
            @DefaultValue("ota") String password,
            @DefaultValue("10") int poolSize) {
    }
}
