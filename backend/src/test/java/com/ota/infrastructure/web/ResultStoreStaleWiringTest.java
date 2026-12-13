package com.ota.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.CachedFlightSearch;
import com.ota.domain.PagedFlightSearcher;
import com.ota.infrastructure.store.ExpiredResultSetCleanup;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** With the store enabled the stale window and the flight wait reach the search and the cleanup (requirement 7.5). */
@Testcontainers
@SpringBootTest(properties = {
    "result-store.enabled=true",
    "result-store.stale-window=PT7M",
    "result-store.single-flight-wait=PT9S"})
class ResultStoreStaleWiringTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("result-store.database.url", POSTGRES::getJdbcUrl);
        registry.add("result-store.database.username", POSTGRES::getUsername);
        registry.add("result-store.database.password", POSTGRES::getPassword);
    }

    @Autowired
    private ApplicationContext context;

    @Test
    void theSettingsReachTheCachedSearchAndTheCleanup() {
        PagedFlightSearcher searcher = context.getBean(PagedFlightSearcher.class);
        assertThat(searcher).isInstanceOf(CachedFlightSearch.class);
        assertThat(ReflectionTestUtils.getField(searcher, "staleWindow")).isEqualTo(Duration.ofMinutes(7));
        assertThat(ReflectionTestUtils.getField(searcher, "flightWait")).isEqualTo(Duration.ofSeconds(9));
        assertThat(ReflectionTestUtils.getField(context.getBean(ExpiredResultSetCleanup.class), "staleWindow"))
                .isEqualTo(Duration.ofMinutes(7));
    }
}
