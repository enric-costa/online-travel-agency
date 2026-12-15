package com.ota.infrastructure.web;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ota.domain.AggregatedResult;
import com.ota.domain.FlightSearch;
import com.ota.domain.FlightSegment;
import com.ota.domain.Markup;
import com.ota.domain.Money;
import com.ota.domain.PricedItinerary;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ProviderOutcome;
import com.ota.domain.ProviderOutcome.Status;
import com.ota.domain.SearchFlights;
import com.ota.domain.SearchInterruptedException;

/**
 * Exercises the itineraries endpoint through Spring MVC with a stubbed {@link SearchFlights}; no
 * provider is called over HTTP.
 */
@WebMvcTest(ItinerariesController.class)
@Import(PagingConfiguration.class)
class ItinerariesControllerTest {

    private static final String PATH = "/api/itineraries";
    private static final String HANDLER_LOGGER = ItinerariesExceptionHandler.class.getName();

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private SearchFlights searchFlights;

    @Autowired
    private CursorCodec codec;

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
    void successBodyHasExactFieldNamesAndRawJsonFormats() throws Exception {
        when(searchFlights.search(any())).thenReturn(new AggregatedResult(
                List.of(
                        offer(ProviderId.ALPHA, "A-1001", new BigDecimal("120.50")),
                        offer(ProviderId.BETA, "B-2002", new BigDecimal("130.00"))),
                List.of(
                        outcome(ProviderId.ALPHA, Status.SUCCESS, 143),
                        outcome(ProviderId.BETA, Status.SUCCESS, 87),
                        outcome(ProviderId.GAMMA, Status.SUCCESS, 12))));

        String body = mockMvc.perform(get(PATH)
                        .param("origin", "MAD").param("destination", "BCN").param("date", "2026-06-01"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.offers.length()").value(2))
                .andExpect(jsonPath("$.offers[0].provider").value("ALPHA"))
                .andExpect(jsonPath("$.offers[0].offerId").value("A-1001"))
                .andExpect(jsonPath("$.offers[0].itineraryId").value("IB|IB3210|MAD|BCN|2026-06-01T08:00:00Z"))
                .andExpect(jsonPath("$.offers[0].price.amount").value(132.55))
                .andExpect(jsonPath("$.offers[0].price.currency").value("EUR"))
                .andExpect(jsonPath("$.offers[0].segments[0].carrierCode").value("IB"))
                .andExpect(jsonPath("$.offers[0].segments[0].carrierName").value("Iberia"))
                .andExpect(jsonPath("$.offers[0].segments[0].flightNumber").value("IB3210"))
                .andExpect(jsonPath("$.offers[0].segments[0].origin").value("MAD"))
                .andExpect(jsonPath("$.offers[0].segments[0].destination").value("BCN"))
                .andExpect(jsonPath("$.offers[0].segments[0].departure").value("2026-06-01T08:00:00Z"))
                .andExpect(jsonPath("$.offers[0].segments[0].arrival").value("2026-06-01T09:15:00Z"))
                .andExpect(jsonPath("$.offers[1].provider").value("BETA"))
                .andExpect(jsonPath("$.providers.length()").value(3))
                .andExpect(jsonPath("$.providers[0].provider").value("ALPHA"))
                .andExpect(jsonPath("$.providers[0].status").value("SUCCESS"))
                .andExpect(jsonPath("$.providers[0].elapsedMs").value(143))
                .andReturn().getResponse().getContentAsString();

        assertThat(body)
                .contains("\"amount\":132.55")
                .contains("\"amount\":143.00")
                .contains("\"departure\":\"2026-06-01T08:00:00Z\"")
                .contains("\"arrival\":\"2026-06-01T09:15:00Z\"");
        assertThat(body.indexOf("A-1001")).isLessThan(body.indexOf("B-2002"));
        verify(searchFlights).search(new FlightSearch("MAD", "BCN", LocalDate.of(2026, 6, 1)));
    }

    @Test
    void partialFailureAnswers200WithFailedAndTimedOutStatuses() throws Exception {
        when(searchFlights.search(any())).thenReturn(new AggregatedResult(
                List.of(offer(ProviderId.ALPHA, "A-1", new BigDecimal("10.00"))),
                List.of(
                        outcome(ProviderId.ALPHA, Status.SUCCESS, 100),
                        outcome(ProviderId.BETA, Status.FAILED, 87),
                        outcome(ProviderId.GAMMA, Status.TIMED_OUT, 6000))));

        mockMvc.perform(search("MAD", "BCN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offers.length()").value(1))
                .andExpect(jsonPath("$.providers[0].status").value("SUCCESS"))
                .andExpect(jsonPath("$.providers[1].provider").value("BETA"))
                .andExpect(jsonPath("$.providers[1].status").value("FAILED"))
                .andExpect(jsonPath("$.providers[2].provider").value("GAMMA"))
                .andExpect(jsonPath("$.providers[2].status").value("TIMED_OUT"))
                .andExpect(jsonPath("$.providers[2].elapsedMs").value(6000));
    }

    @Test
    void emptyResultAnswers200WithEmptyOffersAndThreeProviderEntries() throws Exception {
        when(searchFlights.search(any())).thenReturn(new AggregatedResult(
                List.of(),
                List.of(
                        outcome(ProviderId.ALPHA, Status.SUCCESS, 5),
                        outcome(ProviderId.BETA, Status.SUCCESS, 6),
                        outcome(ProviderId.GAMMA, Status.SUCCESS, 7))));

        mockMvc.perform(search("MAD", "BCN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offers").isArray())
                .andExpect(jsonPath("$.offers.length()").value(0))
                .andExpect(jsonPath("$.providers.length()").value(3))
                .andExpect(jsonPath("$.providers[0].provider").value("ALPHA"))
                .andExpect(jsonPath("$.providers[1].provider").value("BETA"))
                .andExpect(jsonPath("$.providers[2].provider").value("GAMMA"));
    }

    @Test
    void lowerCaseOriginIsSearchedAsUpperCase() throws Exception {
        when(searchFlights.search(any())).thenReturn(emptyResult());

        mockMvc.perform(search("mad", "bCn")).andExpect(status().isOk());

        verify(searchFlights).search(new FlightSearch("MAD", "BCN", LocalDate.of(2026, 6, 1)));
    }

    @Test
    void unknownQueryParameterIsIgnored() throws Exception {
        when(searchFlights.search(any())).thenReturn(emptyResult());

        mockMvc.perform(search("MAD", "BCN").param("colour", "blue"))
                .andExpect(status().isOk());

        verify(searchFlights).search(new FlightSearch("MAD", "BCN", LocalDate.of(2026, 6, 1)));
    }

    @Test
    void postPutAndDeleteAreRejectedWith405() throws Exception {
        mockMvc.perform(post(PATH)).andExpect(status().isMethodNotAllowed());
        mockMvc.perform(put(PATH)).andExpect(status().isMethodNotAllowed());
        mockMvc.perform(delete(PATH)).andExpect(status().isMethodNotAllowed());

        verify(searchFlights, never()).search(any());
    }

    @Test
    void headIsAnsweredFromTheGetMapping() throws Exception {
        when(searchFlights.search(any())).thenReturn(emptyResult());

        mockMvc.perform(head(PATH)
                        .param("origin", "MAD").param("destination", "BCN").param("date", "2026-06-01"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON));
        // MockMvc does not strip the body of a HEAD response; a servlet container does.
    }

    @Test
    void oldFlightsSearchPathIsNotServed() throws Exception {
        mockMvc.perform(get("/api/flights/search")
                        .param("origin", "MAD").param("destination", "BCN").param("date", "2026-06-01"))
                .andExpect(status().isNotFound());

        verify(searchFlights, never()).search(any());
    }

    @Test
    void unexpectedFailureAnswers500AndLogsQueryAndCause() throws Exception {
        IllegalStateException cause = new IllegalStateException("boom-secret");
        when(searchFlights.search(any())).thenThrow(cause);

        // The query string must be part of the URL: .param() does not populate getQueryString().
        String body = mockMvc.perform(get(PATH + "?origin=MAD&destination=BCN&date=2026-06-01"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("boom-secret").doesNotContain("IllegalStateException");
        LogRecord entry = logRecords.stream()
                .filter(record -> record.getLevel().intValue() >= Level.SEVERE.intValue())
                .findFirst()
                .orElseThrow(() -> new AssertionError("no error log entry was written"));
        assertThat(entry.getMessage())
                .contains("origin=MAD")
                .contains("destination=BCN")
                .contains("date=2026-06-01");
        assertThat(entry.getThrown()).isSameAs(cause);
    }

    @Test
    void cursorWithTheStoreDisabledAnswers400AndSearchesNothing() throws Exception {
        com.ota.domain.PageAnchor anchor = new com.ota.domain.PageAnchor(java.util.UUID.randomUUID(),
                new com.ota.domain.SearchKey(LocalDate.of(2026, 6, 1), "MAD", "BCN"),
                com.ota.domain.Direction.FORWARD,
                new com.ota.domain.SortPosition(new BigDecimal("10.00"), "X"), com.ota.domain.OfferFilter.NONE);

        mockMvc.perform(search("MAD", "BCN").param("cursor", codec.encode(anchor)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_CURSOR"));

        verify(searchFlights, never()).search(any());
    }

    @Test
    void firstPageWithTheStoreDisabledHasNullCursors() throws Exception {
        when(searchFlights.search(any())).thenReturn(emptyResult());

        mockMvc.perform(search("MAD", "BCN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.size").value(0))
                .andExpect(jsonPath("$.page.nextCursor").value((Object) null))
                .andExpect(jsonPath("$.page.previousCursor").value((Object) null));
    }

    @Test
    void interruptedSearchAnswers503WithGenericBody() throws Exception {
        when(searchFlights.search(any()))
                .thenThrow(new SearchInterruptedException("interrupted-secret", new InterruptedException()));

        String body = mockMvc.perform(search("MAD", "BCN"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SEARCH_UNAVAILABLE"))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("interrupted-secret").doesNotContain("SearchInterruptedException");
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder search(
            String origin, String destination) {
        return get(PATH).param("origin", origin).param("destination", destination).param("date", "2026-06-01");
    }

    private static AggregatedResult emptyResult() {
        return new AggregatedResult(List.of(), List.of(
                outcome(ProviderId.ALPHA, Status.SUCCESS, 1),
                outcome(ProviderId.BETA, Status.SUCCESS, 1),
                outcome(ProviderId.GAMMA, Status.SUCCESS, 1)));
    }

    private static ProviderOutcome outcome(ProviderId provider, Status status, long millis) {
        return new ProviderOutcome(provider, status, Duration.ofMillis(millis));
    }

    /** Prices the offer with a 10% markup, so the final price differs from the provider price. */
    private static PricedItinerary offer(ProviderId provider, String offerId, BigDecimal amount) {
        FlightSegment segment = new FlightSegment("IB", "Iberia", "IB3210", "MAD", "BCN",
                Instant.parse("2026-06-01T08:00:00Z"), Instant.parse("2026-06-01T09:15:00Z"));
        return PricedItinerary.of(
                new ProviderOffer(provider, offerId, List.of(segment), new Money(amount, "EUR")),
                new Markup(BigDecimal.TEN),
                new Money(BigDecimal.ZERO, "EUR"));
    }
}
