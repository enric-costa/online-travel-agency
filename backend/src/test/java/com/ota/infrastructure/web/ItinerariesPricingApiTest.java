package com.ota.infrastructure.web;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ota.domain.FakeFlightProvider;
import com.ota.domain.FlightSegment;
import com.ota.domain.Markup;
import com.ota.domain.Money;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.SearchFlights;

/**
 * Exercises the itineraries endpoint with the real {@link SearchFlights} (default 5% markup) over
 * fake providers, so cheapest selection and pricing are visible in the JSON.
 */
@WebMvcTest(ItinerariesController.class)
@Import({ItinerariesPricingApiTest.Config.class, PagingConfiguration.class})
class ItinerariesPricingApiTest {

    private static final String SOLD_DATE = "2026-06-01";
    private static final String PATH = "/api/itineraries";

    @TestConfiguration
    static class Config {
        @Bean(destroyMethod = "shutdownNow")
        ExecutorService executor() {
            return Executors.newVirtualThreadPerTaskExecutor();
        }

        /** Sells the itinerary only on {@link #SOLD_DATE}; any other date has no offers. */
        private static FakeFlightProvider selling(ProviderId provider, String id, String amount) {
            return FakeFlightProvider.answering(provider, Duration.ZERO,
                    search -> search.date().toString().equals(SOLD_DATE)
                            ? List.of(offer(provider, id, amount)) : List.of());
        }

        @Bean
        SearchFlights searchFlights(ExecutorService executor) {
            return new SearchFlights(
                    List.of(
                            selling(ProviderId.ALPHA, "A-1", "100.00"),
                            selling(ProviderId.BETA, "B-1", "120.00"),
                            FakeFlightProvider.returning(ProviderId.GAMMA, List.of())),
                    executor, Duration.ofSeconds(2), com.ota.domain.TestPolicies.markup(new Markup(new BigDecimal("5"))),
                    com.ota.domain.TestValidators.acceptAll(), com.ota.domain.TestPolicies.noSurcharge());
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    void sameItinerarySoldTwiceReturnsOneCheapestOfferWithMarkupAndItineraryId() throws Exception {
        mockMvc.perform(get(PATH).param("origin", "MAD").param("destination", "BCN").param("date", "2026-06-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offers.length()").value(1))
                .andExpect(jsonPath("$.offers[0].provider").value("ALPHA"))
                .andExpect(jsonPath("$.offers[0].price.amount").value(105.00))
                .andExpect(jsonPath("$.offers[0].itineraryId").isNotEmpty())
                .andExpect(jsonPath("$.providers.length()").value(3));
    }

    @Test
    void offerJsonDoesNotExposeBasePriceOrMarkupPercent() throws Exception {
        String body = mockMvc.perform(
                        get(PATH).param("origin", "MAD").param("destination", "BCN").param("date", "2026-06-01"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("basePrice").doesNotContain("markupPercent").doesNotContain("100.00");
    }

    @Test
    void noOffersReturnsEmptyListWithProviderStatuses() throws Exception {
        mockMvc.perform(get(PATH).param("origin", "MAD").param("destination", "BCN").param("date", "2026-06-02"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offers").isArray())
                .andExpect(jsonPath("$.offers.length()").value(0))
                .andExpect(jsonPath("$.providers.length()").value(3))
                .andExpect(jsonPath("$.providers[0].status").value("SUCCESS"));
    }

    private static ProviderOffer offer(ProviderId provider, String id, String amount) {
        FlightSegment segment = new FlightSegment("IB", "Iberia", "IB3210", "MAD", "BCN",
                Instant.parse("2026-06-01T08:00:00Z"), Instant.parse("2026-06-01T09:15:00Z"));
        return new ProviderOffer(provider, id, List.of(segment), new Money(new BigDecimal(amount), "EUR"));
    }
}
