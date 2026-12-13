package com.ota.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ota.domain.AggregatedResult;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOutcome;
import com.ota.domain.ProviderOutcome.Status;
import com.ota.domain.SearchFlights;
import com.ota.domain.SearchInterruptedException;
import java.text.MessageFormat;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Endpoint contract of spec 010 through Spring MVC with a stubbed {@link SearchFlights}: when the
 * 503 applies and when the other statuses keep their shapes.
 */
@WebMvcTest(ItinerariesController.class)
@Import(PagingConfiguration.class)
class ItinerariesAvailabilityApiTest {

    private static final String PATH = "/api/itineraries";
    private static final String HANDLER_LOGGER = ItinerariesExceptionHandler.class.getName();

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private SearchFlights searchFlights;

    private final List<LogRecord> logRecords = new CopyOnWriteArrayList<>();
    private Logger handlerLogger;
    private Level originalLevel;
    private Handler captureHandler;

    @BeforeEach
    void captureLogs() {
        handlerLogger = Logger.getLogger(HANDLER_LOGGER);
        originalLevel = handlerLogger.getLevel();
        handlerLogger.setLevel(Level.ALL);
        captureHandler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                logRecords.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        handlerLogger.addHandler(captureHandler);
    }

    @AfterEach
    void releaseLogs() {
        handlerLogger.removeHandler(captureHandler);
        handlerLogger.setLevel(originalLevel);
    }

    @Test
    void totalFailureAnswers503ProblemJsonWithProvidersAndNoOffers() throws Exception {
        when(searchFlights.search(any())).thenReturn(new AggregatedResult(List.of(), List.of(
                outcome(ProviderId.ALPHA, Status.FAILED, 12),
                outcome(ProviderId.BETA, Status.TIMED_OUT, 6000),
                outcome(ProviderId.GAMMA, Status.FAILED, 9))));

        mockMvc.perform(search())
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.code").value("ALL_PROVIDERS_UNAVAILABLE"))
                .andExpect(jsonPath("$.title").value("All providers unavailable"))
                .andExpect(jsonPath("$.offers").doesNotExist())
                .andExpect(jsonPath("$.providers.length()").value(3))
                .andExpect(jsonPath("$.providers[0].provider").value("ALPHA"))
                .andExpect(jsonPath("$.providers[0].status").value("FAILED"))
                .andExpect(jsonPath("$.providers[0].elapsedMs").value(12))
                .andExpect(jsonPath("$.providers[1].provider").value("BETA"))
                .andExpect(jsonPath("$.providers[1].status").value("TIMED_OUT"))
                .andExpect(jsonPath("$.providers[1].elapsedMs").value(6000))
                .andExpect(jsonPath("$.providers[2].provider").value("GAMMA"))
                .andExpect(jsonPath("$.providers[2].status").value("FAILED"));
    }

    @Test
    void totalFailureWritesOneWarningWithSearchParametersAndEveryProviderStatus() throws Exception {
        when(searchFlights.search(any())).thenReturn(new AggregatedResult(List.of(), List.of(
                outcome(ProviderId.ALPHA, Status.FAILED, 12),
                outcome(ProviderId.BETA, Status.TIMED_OUT, 6000),
                outcome(ProviderId.GAMMA, Status.FAILED, 9))));

        mockMvc.perform(search()).andExpect(status().isServiceUnavailable());

        List<LogRecord> warnings = logRecords.stream()
                .filter(record -> record.getLevel().intValue() == Level.WARNING.intValue())
                .toList();
        assertThat(warnings).hasSize(1);
        LogRecord entry = warnings.get(0);
        assertThat(entry.getThrown()).isNull();
        assertThat(render(entry))
                .contains("MAD")
                .contains("BCN")
                .contains("2026-06-01")
                .contains("ALPHA=FAILED")
                .contains("BETA=TIMED_OUT")
                .contains("GAMMA=FAILED");
    }

    @Test
    void interruptedSearchStaysSearchUnavailableWithoutProviders() throws Exception {
        when(searchFlights.search(any()))
                .thenThrow(new SearchInterruptedException("interrupted", new InterruptedException()));

        mockMvc.perform(search())
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SEARCH_UNAVAILABLE"))
                .andExpect(jsonPath("$.providers").doesNotExist())
                .andExpect(jsonPath("$.offers").doesNotExist());
    }

    @Test
    void invalidRequestAnswers400WithErrorsAndQueriesNoProvider() throws Exception {
        mockMvc.perform(get(PATH).param("origin", "MAD").param("destination", "BCN").param("date", "2026-02-30"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.errors").isArray())
                .andExpect(jsonPath("$.errors[0].parameter").value("date"))
                .andExpect(jsonPath("$.providers").doesNotExist());

        verify(searchFlights, never()).search(any());
    }

    @Test
    void unexpectedFailureAnswers500InternalError() throws Exception {
        when(searchFlights.search(any())).thenThrow(new IllegalStateException("boom"));

        mockMvc.perform(search())
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.providers").doesNotExist());
    }

    @Test
    void oneFailedAndOneSuccessfulProviderAnswers200() throws Exception {
        when(searchFlights.search(any())).thenReturn(new AggregatedResult(List.of(), List.of(
                outcome(ProviderId.ALPHA, Status.FAILED, 12),
                outcome(ProviderId.BETA, Status.SUCCESS, 30))));

        mockMvc.perform(search())
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.providers[0].status").value("FAILED"))
                .andExpect(jsonPath("$.providers[1].status").value("SUCCESS"));
    }

    @Test
    void successWithNoOffersAnswers200WithEmptyOffersArray() throws Exception {
        when(searchFlights.search(any())).thenReturn(new AggregatedResult(List.of(), List.of(
                outcome(ProviderId.ALPHA, Status.SUCCESS, 5),
                outcome(ProviderId.BETA, Status.SUCCESS, 6),
                outcome(ProviderId.GAMMA, Status.SUCCESS, 7))));

        mockMvc.perform(search())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offers").isArray())
                .andExpect(jsonPath("$.offers.length()").value(0));
    }

    private static MockHttpServletRequestBuilder search() {
        return get(PATH).param("origin", "MAD").param("destination", "BCN").param("date", "2026-06-01");
    }

    private static ProviderOutcome outcome(ProviderId provider, Status status, long millis) {
        return new ProviderOutcome(provider, status, Duration.ofMillis(millis));
    }

    /** Renders the message with its parameters, whether or not the logging bridge already did. */
    private static String render(LogRecord record) {
        Object[] parameters = record.getParameters();
        return parameters == null || parameters.length == 0
                ? record.getMessage()
                : MessageFormat.format(record.getMessage(), parameters);
    }
}
