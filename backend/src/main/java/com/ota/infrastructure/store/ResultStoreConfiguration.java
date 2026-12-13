package com.ota.infrastructure.store;

import com.ota.domain.CachedFlightSearch;
import com.ota.domain.PagedFlightSearcher;
import com.ota.domain.ResultTtl;
import com.ota.domain.SearchFlights;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Clock;
import java.time.Duration;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Composition point of the result store. Active only when {@code result-store.enabled=true}; otherwise no
 * DataSource, no {@link CachedFlightSearch} and no cleanup exist and the controller uses the live search.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "result-store.enabled", havingValue = "true")
@EnableConfigurationProperties(ResultStoreProperties.class)
@EnableScheduling
public class ResultStoreConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean(destroyMethod = "close")
    HikariDataSource resultStoreDataSource(ResultStoreProperties properties) {
        ResultStoreProperties.Database database = properties.database();
        HikariConfig config = new HikariConfig();
        config.setPoolName("result-store");
        config.setJdbcUrl(database.url());
        config.setUsername(database.username());
        config.setPassword(database.password());
        return new HikariDataSource(config);
    }

    @Bean
    PostgresResultStore postgresResultStore(DataSource resultStoreDataSource) {
        Flyway.configure().dataSource(resultStoreDataSource).load().migrate();
        return new PostgresResultStore(resultStoreDataSource);
    }

    @Bean
    ResultTtl resultTtl(ResultStoreProperties properties) {
        return new ResultTtl(
                positive("result-store.complete-ttl", properties.completeTtl()),
                positive("result-store.partial-ttl", properties.partialTtl()));
    }

    @Bean
    PagedFlightSearcher cachedFlightSearch(
            SearchFlights live, PostgresResultStore store, ResultTtl ttl, Clock clock,
            ResultStoreProperties properties) {
        return new CachedFlightSearch(live, store, ttl, pageSize(properties.pageSize()), clock,
                nonNegative("result-store.stale-window", properties.staleWindow()),
                positive("result-store.single-flight-wait", properties.singleFlightWait()));
    }

    @Bean
    ExpiredResultSetCleanup expiredResultSetCleanup(PostgresResultStore store, Clock clock,
            ResultStoreProperties properties) {
        positive("result-store.cleanup-interval", properties.cleanupInterval());
        return new ExpiredResultSetCleanup(store, clock,
                nonNegative("result-store.stale-window", properties.staleWindow()));
    }

    static Duration nonNegative(String setting, Duration value) {
        if (value == null) {
            throw new IllegalStateException(setting + " must be set to zero or a positive duration but was missing");
        }
        if (value.isNegative()) {
            throw new IllegalStateException(
                    setting + " must be zero or a positive duration but was '" + value + "'");
        }
        return value;
    }

    static Duration positive(String setting, Duration value) {
        if (value == null) {
            throw new IllegalStateException(setting + " must be set to a positive duration but was missing");
        }
        if (value.isZero() || value.isNegative()) {
            throw new IllegalStateException(setting + " must be a positive duration but was '" + value + "'");
        }
        return value;
    }

    static int pageSize(Integer value) {
        String setting = "result-store.page-size";
        if (value == null) {
            throw new IllegalStateException(setting + " must be set to a positive number but was missing");
        }
        if (value <= 0) {
            throw new IllegalStateException(setting + " must be a positive number but was '" + value + "'");
        }
        return value;
    }
}
