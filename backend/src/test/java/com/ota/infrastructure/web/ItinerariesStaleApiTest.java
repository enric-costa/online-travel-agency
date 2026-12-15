package com.ota.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ota.domain.FlightSearch;
import com.ota.domain.FlightSegment;
import com.ota.domain.FlightWaitTimeoutException;
import com.ota.domain.Markup;
import com.ota.domain.Money;
import com.ota.domain.OfferFilter;
import com.ota.domain.PagedFlightSearcher;
import com.ota.domain.PricedItinerary;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ProviderOutcome;
import com.ota.domain.SearchPage;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The {@code page.stale} flag and the single flight wait timeout through Spring MVC, with a stubbed
 * {@link PagedFlightSearcher} (requirements 2.9, 8.1 to 8.3).
 */
@WebMvcTest(value = ItinerariesController.class, properties = "result-store.enabled=true")
@Import(PagingConfiguration.class)
class ItinerariesStaleApiTest {

    private static final String PATH = "/api/itineraries";
    private static final FlightSearch SEARCH = new FlightSearch("MAD", "BCN", LocalDate.of(2026, 6, 1));

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PagedFlightSearcher pagedSearcher;

    @Test
    void staleIsFalseOnALiveOrStoredAnswer() throws Exception {
        when(pagedSearcher.firstPage(SEARCH, OfferFilter.NONE)).thenReturn(new SearchPage(
                List.of(offer()), outcomes(ProviderOutcome.Status.SUCCESS), Optional.empty(), Optional.empty()));

        mockMvc.perform(search()).andExpect(status().isOk())
                .andExpect(jsonPath("$.page.stale").value(false));
    }

    @Test
    void staleIsTrueOnAStaleAnswerWithNoCursors() throws Exception {
        when(pagedSearcher.firstPage(SEARCH, OfferFilter.NONE)).thenReturn(new SearchPage(
                List.of(offer()), outcomes(ProviderOutcome.Status.SUCCESS), Optional.empty(), Optional.empty(), true));

        mockMvc.perform(search()).andExpect(status().isOk())
                .andExpect(jsonPath("$.page.stale").value(true))
                .andExpect(jsonPath("$.page.nextCursor").value((Object) null))
                .andExpect(jsonPath("$.page.previousCursor").value((Object) null));
    }

    @Test
    void flightWaitTimeoutAnswers503SearchUnavailableWithGenericBody() throws Exception {
        when(pagedSearcher.firstPage(SEARCH, OfferFilter.NONE))
                .thenThrow(new FlightWaitTimeoutException("wait-secret"));

        String body = mockMvc.perform(search())
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SEARCH_UNAVAILABLE"))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("wait-secret").doesNotContain("FlightWaitTimeoutException")
                .doesNotContain("at com.ota");
    }

    private static MockHttpServletRequestBuilder search() {
        return get(PATH).param("origin", "MAD").param("destination", "BCN").param("date", "2026-06-01");
    }

    private static List<ProviderOutcome> outcomes(ProviderOutcome.Status status) {
        return List.of(ProviderId.ALPHA, ProviderId.BETA, ProviderId.GAMMA).stream()
                .map(p -> new ProviderOutcome(p, status, Duration.ofMillis(1)))
                .toList();
    }

    private static PricedItinerary offer() {
        FlightSegment segment = new FlightSegment("IB", "Iberia", "IB3210", "MAD", "BCN",
                Instant.parse("2026-06-01T08:00:00Z"), Instant.parse("2026-06-01T09:15:00Z"));
        return PricedItinerary.of(
                new ProviderOffer(ProviderId.ALPHA, "A-1", List.of(segment), new Money(new BigDecimal("100.00"), "EUR")),
                new Markup(BigDecimal.TEN),
                new Money(BigDecimal.ZERO, "EUR"));
    }
}
