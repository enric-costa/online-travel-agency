package com.ota.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.CachedFlightSearch;
import com.ota.domain.SearchFlights;
import com.ota.domain.UnpagedFlightSearch;
import com.ota.infrastructure.store.PostgresResultStore;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;

/** With the store disabled the application behaves as before: live search, no database (requirement 9.3). */
@SpringBootTest(properties = "result-store.enabled=false")
class ResultStoreDisabledWiringTest {

    @Autowired
    private ItinerariesController controller;

    @Autowired
    private SearchFlights searchFlights;

    @Autowired
    private ApplicationContext context;

    @Test
    void controllerReceivesTheUnpagedAdapterOverTheLiveSearch() {
        Object searcher = ReflectionTestUtils.getField(controller, "flightSearcher");
        assertThat(searcher).isInstanceOf(UnpagedFlightSearch.class);
        assertThat(ReflectionTestUtils.getField(searcher, "live")).isSameAs(searchFlights);
    }

    @Test
    void noStoreBeansAreCreated() {
        assertThat(context.getBeansOfType(DataSource.class)).isEmpty();
        assertThat(context.getBeansOfType(CachedFlightSearch.class)).isEmpty();
        assertThat(context.getBeansOfType(PostgresResultStore.class)).isEmpty();
    }
}
