package com.ota.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.ota.domain.CarrierType;
import com.ota.domain.FakeFlightProvider;
import com.ota.domain.FlightSegment;
import com.ota.domain.Markup;
import com.ota.domain.MarkupPolicy;
import com.ota.domain.Money;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.SearchFlights;
import com.ota.domain.TestPolicies;
import com.ota.domain.TestValidators;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The budget carrier markup through the itineraries endpoint: an FR itinerary with a base price of 100.00 sells
 * at 112.00 with the default markups, and the JSON exposes neither the markup nor the surcharge.
 *
 * <b>Validates: Requirements 5.6, 7.1, 7.2, 7.3, 7.4, 9.8</b>
 */
@WebMvcTest(value = ItinerariesController.class, properties = "result-store.enabled=false")
@Import({ItinerariesBudgetMarkupApiTest.Config.class, PagingConfiguration.class})
class ItinerariesBudgetMarkupApiTest {

    private static final String PATH = "/api/itineraries";

    @TestConfiguration
    static class Config {

        @Bean(destroyMethod = "shutdownNow")
        ExecutorService executor() {
            return Executors.newVirtualThreadPerTaskExecutor();
        }

        @Bean
        SearchFlights searchFlights(ExecutorService executor) {
            Map<String, CarrierType> types = Map.of("FR", CarrierType.BUDGET);
            MarkupPolicy markups = new MarkupPolicy(
                    new Markup(new BigDecimal("5")), new Markup(new BigDecimal("12")),
                    code -> Optional.ofNullable(types.get(code)));
            FlightSegment segment = new FlightSegment("FR", "Ryanair", "FR1234", "MAD", "BCN",
                    Instant.parse("2026-06-01T08:00:00Z"), Instant.parse("2026-06-01T09:15:00Z"));
            return new SearchFlights(
                    List.of(
                            FakeFlightProvider.returning(ProviderId.ALPHA, List.of(new ProviderOffer(
                                    ProviderId.ALPHA, "A-1", List.of(segment),
                                    new Money(new BigDecimal("100.00"), "EUR")))),
                            FakeFlightProvider.returning(ProviderId.BETA, List.of()),
                            FakeFlightProvider.returning(ProviderId.GAMMA, List.of())),
                    executor, Duration.ofSeconds(2), markups, TestValidators.acceptAll(),
                    TestPolicies.noSurcharge());
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    void budgetItineraryIsPricedAt112() throws Exception {
        String body = body(search());
        BigDecimal price = new BigDecimal(JsonPath.<Number>read(body, "$.offers[0].price.amount").toString());
        assertThat(price).isEqualByComparingTo("112.00");
    }

    @Test
    void offerJsonHasNoMarkupOrSurchargeField() throws Exception {
        String body = body(search());
        assertThat(JsonPath.<Map<String, Object>>read(body, "$.offers[0]"))
                .doesNotContainKey("markup").doesNotContainKey("markupPercent")
                .doesNotContainKey("surcharge").doesNotContainKey("basePrice");
        assertThat(body).doesNotContain("markup").doesNotContain("surcharge");
    }

    @Test
    void maxPriceEqualToTheBudgetPriceIncludesTheItinerary() throws Exception {
        mockMvc.perform(search().param("maxPrice", "112.00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offers.length()").value(1));
    }

    @Test
    void maxPriceOneCentBelowTheBudgetPriceExcludesTheItinerary() throws Exception {
        mockMvc.perform(search().param("maxPrice", "111.99"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offers.length()").value(0));
    }

    private String body(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request).andExpect(status().isOk())
                .andExpect(jsonPath("$.offers.length()").value(1))
                .andReturn().getResponse().getContentAsString();
    }

    private static MockHttpServletRequestBuilder search() {
        return get(PATH).param("origin", "MAD").param("destination", "BCN").param("date", "2026-06-01");
    }
}
