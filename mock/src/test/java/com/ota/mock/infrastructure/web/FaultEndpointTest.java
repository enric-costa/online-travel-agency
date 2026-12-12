package com.ota.mock.infrastructure.web;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ota.mock.domain.CatalogueGenerator;
import com.ota.mock.domain.CatalogueWindow;
import com.ota.mock.domain.DailyVolume;
import com.ota.mock.domain.FaultDecision;
import com.ota.mock.domain.FaultPolicy;
import com.ota.mock.domain.FlightSearch;
import com.ota.mock.domain.ProviderId;
import com.ota.mock.domain.SearchCriteria;
import com.ota.mock.infrastructure.FaultInjector;
import com.ota.mock.infrastructure.Sleeper;
import com.ota.mock.infrastructure.format.JsonFlightWriter;

/**
 * Fault behaviour of the search endpoint with a recording sleeper, so no test waits for a delay. The
 * context holds one primary injector that forwards to a fresh {@code new FaultInjector(policy, sleeper)}
 * per test, which lets each test choose its own policy and start from request number 1.
 *
 * <p><b>Validates: Requirements 2.5, 2.6, 2.7, 3.1, 3.2, 3.6, 3.7, 4.7, 5.1, 8.6</b>
 */
@SpringBootTest(properties = {"mock.provider-id=ALPHA", "mock.format=JSON", "mock.seed=42",
        "mock.min-itineraries-per-day=10", "mock.max-itineraries-per-day=20"})
@AutoConfigureMockMvc
@Import(FaultEndpointTest.FaultTestConfiguration.class)
class FaultEndpointTest {

    private static final String FAILURE_BODY = "simulated provider failure";
    private static final String VALID_QUERY_ORIGIN = "MAD";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    SwitchableFaultInjector injector;

    @Autowired
    RecordingSleeper sleeper;

    @BeforeEach
    void reset() {
        sleeper.delays.clear();
        useFaults(FaultPolicy.OFF);
    }

    @Test
    void aFullFailurePolicyAnswers500WithTheSimulatedBodyAndRecordsTheDelay() throws Exception {
        FaultPolicy policy = new FaultPolicy(100, 900, new BigDecimal("100"), 7);
        useFaults(policy);

        mockMvc.perform(get("/itineraries"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andExpect(content().string(FAILURE_BODY));

        FaultDecision first = policy.decide(1);
        assertTrue(first.failure());
        assertEquals(List.of(first.delayMillis()), sleeper.delays);
    }

    @Test
    void aZeroFailurePolicyReturnsTheBodyTheMockReturnedBeforeThisSpec() throws Exception {
        useFaults(new FaultPolicy(10, 50, BigDecimal.ZERO, 7));

        mockMvc.perform(get("/itineraries"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().string(expectedBody()));

        assertEquals(1, sleeper.delays.size());
    }

    @Test
    void invalidParametersAnswer400RecordNoSleepAndTakeNoRequestNumber() throws Exception {
        FaultPolicy policy = new FaultPolicy(100, 900, new BigDecimal("100"), 7);
        useFaults(policy);

        mockMvc.perform(get("/itineraries").param("origin", "MA")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/itineraries").param("destination", "LONDON")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/itineraries").param("date", "15-03-2026")).andExpect(status().isBadRequest());
        assertTrue(sleeper.delays.isEmpty());

        mockMvc.perform(get("/itineraries").param("origin", VALID_QUERY_ORIGIN))
                .andExpect(status().isInternalServerError());

        // The first valid request still gets request number 1.
        assertEquals(List.of(policy.decide(1).delayMillis()), sleeper.delays);
    }

    @Test
    void healthRecordsNoSleepAndAnswers200UnderAFullFailurePolicy() throws Exception {
        useFaults(new FaultPolicy(100, 900, new BigDecimal("100"), 7));

        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        assertTrue(sleeper.delays.isEmpty());
    }

    @Test
    void withNoSettingsManyRequestsRecordNoDelayAndNeverFail() throws Exception {
        useFaults(FaultPolicy.OFF);
        String expected = expectedBody();

        for (int i = 0; i < 50; i++) {
            mockMvc.perform(get("/itineraries"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(expected));
        }

        assertEquals(50, sleeper.delays.size());
        assertFalse(sleeper.delays.stream().anyMatch(delay -> delay != 0));
    }

    private void useFaults(FaultPolicy policy) {
        injector.delegate = new FaultInjector(policy, sleeper);
    }

    private static String expectedBody() {
        var catalogue = CatalogueGenerator.generate(42L, new CatalogueWindow(LocalDate.of(2026, 1, 1), 7),
                new DailyVolume(10, 20));
        return new JsonFlightWriter().write(
                new FlightSearch(catalogue).search(ProviderId.ALPHA, SearchCriteria.any()));
    }

    /** Records each requested delay instead of waiting. */
    static class RecordingSleeper implements Sleeper {
        final List<Long> delays = new CopyOnWriteArrayList<>();

        @Override
        public void sleep(long millis) {
            delays.add(millis);
        }
    }

    /** The injector the controller receives; forwards to the injector the current test built. */
    static class SwitchableFaultInjector extends FaultInjector {
        volatile FaultInjector delegate;

        SwitchableFaultInjector() {
            super(FaultPolicy.OFF, millis -> { });
        }

        @Override
        public FaultDecision next() {
            return delegate.next();
        }
    }

    @TestConfiguration
    static class FaultTestConfiguration {
        @Bean
        RecordingSleeper recordingSleeper() {
            return new RecordingSleeper();
        }

        @Bean
        @Primary
        SwitchableFaultInjector switchableFaultInjector() {
            return new SwitchableFaultInjector();
        }
    }
}
