package com.ota.infrastructure.web;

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
import com.ota.domain.TestValidators;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
 * With the result store disabled the filters apply to the live result: the real {@link SearchFlights} over
 * fake providers, adapted by the unpaged search, with no cursors.
 *
 * <b>Validates: Requirements 5.5, 7.4</b>
 */
@WebMvcTest(value = ItinerariesController.class, properties = "result-store.enabled=false")
@Import({ItinerariesFilterStoreDisabledApiTest.Config.class, PagingConfiguration.class})
class ItinerariesFilterStoreDisabledApiTest {

    private static final String PATH = "/api/itineraries";

    @TestConfiguration
    static class Config {
        @Bean(destroyMethod = "shutdownNow")
        ExecutorService executor() {
            return Executors.newVirtualThreadPerTaskExecutor();
        }

        /** Markup 10%: base 100, 200 and 300 sell at 110.00, 220.00 and 330.00. */
        @Bean
        SearchFlights searchFlights(ExecutorService executor) {
            return new SearchFlights(
                    List.of(
                            FakeFlightProvider.returning(ProviderId.ALPHA, List.of(
                                    offer("A-IB", "IB", "IB1000", "100.00"),
                                    offer("A-VY", "VY", "VY2000", "200.00"))),
                            FakeFlightProvider.returning(ProviderId.BETA, List.of(
                                    offer("B-AF", "AF", "AF3000", "300.00"))),
                            FakeFlightProvider.returning(ProviderId.GAMMA, List.of())),
                    executor, Duration.ofSeconds(2), com.ota.domain.TestPolicies.markup(new Markup(BigDecimal.TEN)), TestValidators.acceptAll(), com.ota.domain.TestPolicies.noSurcharge());
        }

        private static ProviderOffer offer(String id, String carrier, String flight, String amount) {
            // Distinct departure per offer, so the three itineraries have different keys.
            Instant departure = Instant.parse("2026-06-01T08:00:00Z").plusSeconds(60L * (carrier.charAt(0) % 60));
            FlightSegment segment = new FlightSegment(carrier, carrier + " Air", flight, "MAD", "BCN",
                    departure, departure.plus(Duration.ofMinutes(75)));
            return new ProviderOffer(id.startsWith("A") ? ProviderId.ALPHA : ProviderId.BETA, id,
                    List.of(segment), new Money(new BigDecimal(amount), "EUR"));
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    void withoutFiltersEveryLiveOfferIsReturnedByPrice() throws Exception {
        mockMvc.perform(search())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offers.length()").value(3))
                .andExpect(jsonPath("$.page.nextCursor").value((Object) null))
                .andExpect(jsonPath("$.page.previousCursor").value((Object) null));
    }

    @Test
    void maxPriceFiltersTheLiveResultInclusively() throws Exception {
        mockMvc.perform(search().param("maxPrice", "220"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offers.length()").value(2))
                .andExpect(jsonPath("$.offers[0].offerId").value("A-IB"))
                .andExpect(jsonPath("$.offers[1].offerId").value("A-VY"))
                .andExpect(jsonPath("$.providers.length()").value(3));
    }

    @Test
    void carrierFiltersTheLiveResultCaseInsensitively() throws Exception {
        mockMvc.perform(search().param("carrier", "af", "vy"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offers.length()").value(2))
                .andExpect(jsonPath("$.offers[0].offerId").value("A-VY"))
                .andExpect(jsonPath("$.offers[1].offerId").value("B-AF"));
    }

    @Test
    void maxPriceAndCarrierCombine() throws Exception {
        mockMvc.perform(search().param("maxPrice", "220.00").param("carrier", "VY", "AF"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offers.length()").value(1))
                .andExpect(jsonPath("$.offers[0].offerId").value("A-VY"));
    }

    @Test
    void aFilterMatchingNothingAnswersAnEmptyPageWithProviderStatuses() throws Exception {
        mockMvc.perform(search().param("maxPrice", "0").param("carrier", "ZZ"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offers.length()").value(0))
                .andExpect(jsonPath("$.providers.length()").value(3))
                .andExpect(jsonPath("$.page.size").value(0));
    }

    private static MockHttpServletRequestBuilder search() {
        return get(PATH).param("origin", "MAD").param("destination", "BCN").param("date", "2026-06-01");
    }
}
