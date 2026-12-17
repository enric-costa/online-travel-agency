package com.ota.infrastructure.cache;

import java.time.Clock;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.ota.domain.PagedFlightProviderPort;
import com.ota.infrastructure.provider.RuleApplyingFlightProvider;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

/**
 * Composition point of the search cache: its own connection pool, its schema, and the
 * {@link PostgresCachedFlightProvider} that the use case calls. The schema is created when the application
 * starts, so a database that cannot be reached stops the start.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CacheProperties.class)
public class CacheConfiguration {

    @Bean(destroyMethod = "close")
    HikariDataSource cacheDataSource(CacheProperties properties) {
        CacheProperties.Database database = properties.database();
        HikariConfig config = new HikariConfig();
        config.setPoolName("search-cache");
        config.setJdbcUrl(database.url());
        config.setUsername(database.username());
        config.setPassword(database.password());
        config.setMaximumPoolSize(database.poolSize());
        return new HikariDataSource(config);
    }

    /**
     * The one port the use case sees: the rule-applying provider behind the Postgres cache, which also applies
     * the filters. Flyway keeps its history in its own table, so it does not clash with other schemas in the
     * same database.
     */
    @Bean
    PagedFlightProviderPort flightProvider(
            RuleApplyingFlightProvider ruleApplyingFlightProvider, DataSource cacheDataSource, CacheProperties properties) {
        Flyway.configure()
                .dataSource(cacheDataSource)
                .table("flight_search_cache_schema_history")
                .load()
                .migrate();
        return new PostgresCachedFlightProvider(
                ruleApplyingFlightProvider,
                new JdbcTemplate(cacheDataSource),
                new TransactionTemplate(new DataSourceTransactionManager(cacheDataSource)),
                properties.ttl(),
                Clock.systemUTC());
    }
}
