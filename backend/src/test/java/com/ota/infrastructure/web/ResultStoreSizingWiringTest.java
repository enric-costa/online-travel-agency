package com.ota.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.infrastructure.store.PostgresResultStore;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Spec 016, requirements 6.3 and 9.1: the enabled context passes the sizing settings to the writer and the pool. */
@Testcontainers
@SpringBootTest(properties = {
    "result-store.enabled=true", "result-store.chunk-size=7", "result-store.database.pool-size=3"})
class ResultStoreSizingWiringTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("result-store.database.url", POSTGRES::getJdbcUrl);
        registry.add("result-store.database.username", POSTGRES::getUsername);
        registry.add("result-store.database.password", POSTGRES::getPassword);
    }

    @Autowired
    private PostgresResultStore store;

    @Autowired
    private HikariDataSource dataSource;

    @Test
    void theConfiguredChunkSizeReachesTheStore() {
        assertThat(ReflectionTestUtils.getField(store, "chunkSize")).isEqualTo(7);
    }

    @Test
    void theConfiguredPoolSizeReachesTheConnectionPool() {
        assertThat(dataSource.getMaximumPoolSize()).isEqualTo(3);
    }
}
