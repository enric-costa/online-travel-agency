package com.ota.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.CachedFlightSearch;
import com.ota.domain.PagedFlightSearcher;
import com.ota.domain.SearchFlights;
import com.ota.infrastructure.store.PostgresResultStore;
import javax.sql.DataSource;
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

/** With the store enabled the controller receives the caching decorator (requirements 8.4, 9.1, 9.2). */
@Testcontainers
@SpringBootTest(properties = "result-store.enabled=true")
class ResultStoreWiringTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("result-store.database.url", POSTGRES::getJdbcUrl);
        registry.add("result-store.database.username", POSTGRES::getUsername);
        registry.add("result-store.database.password", POSTGRES::getPassword);
    }

    @Autowired
    private ItinerariesController controller;

    @Autowired
    private ApplicationContext context;

    @Test
    void thePagedSearcherIsTheCachedFlightSearchAndTheControllerUsesIt() {
        assertThat(context.getBeansOfType(PagedFlightSearcher.class).values())
                .singleElement().isInstanceOf(CachedFlightSearch.class);
        assertThat(ReflectionTestUtils.getField(controller, "flightSearcher"))
                .isSameAs(context.getBean(PagedFlightSearcher.class));
        assertThat(context.getBeansOfType(com.ota.domain.FlightSearcher.class)).hasSize(1);
    }

    @Test
    void liveSearchBeanStillExistsAndHasADataSourceBehindTheStore() {
        assertThat(context.getBeansOfType(SearchFlights.class)).hasSize(1);
        assertThat(context.getBeansOfType(DataSource.class)).hasSize(1);
        assertThat(context.getBeansOfType(PostgresResultStore.class)).hasSize(1);
    }
}
