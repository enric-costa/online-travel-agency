package com.ota.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ota.domain.AirportDirectory;
import com.ota.domain.BlockedCountries;
import com.ota.domain.FakeFlightProvider;
import com.ota.domain.FlightSegment;
import com.ota.domain.FuelSurchargePolicy;
import com.ota.domain.Markup;
import com.ota.domain.Money;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.SearchFlights;
import com.ota.domain.TestValidators;
import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The fuel surcharge through the itineraries endpoint: the real {@link SearchFlights} over fake providers, a
 * fake airport directory and a switchable blocklist, with the result store disabled so every request is live.
 *
 * <b>Validates: Requirements 5.3, 7.1, 7.2, 7.3, 7.4</b>
 */
@WebMvcTest(value = ItinerariesController.class, properties = "result-store.enabled=false")
@Import({ItinerariesSurchargeApiTest.Config.class, PagingConfiguration.class})
class ItinerariesSurchargeApiTest {

    private static final String PATH = "/api/itineraries";
    private static final AtomicReference<Set<String>> BLOCKED = new AtomicReference<>(Set.of());

    @TestConfiguration
    static class Config {
        @Bean(destroyMethod = "shutdownNow")
        ExecutorService executor() {
            return Executors.newVirtualThreadPerTaskExecutor();
        }

        /** Markup 5%: base 100.00 sells at 105.00, or 150.00 when MAD is in a blocked country. */
        @Bean
        SearchFlights searchFlights(ExecutorService executor) {
            AirportDirectory directory = code -> Optional.of("MAD".equals(code) ? "ES" : "GB");
            BlockedCountries blocked = country -> BLOCKED.get().contains(country);
            FlightSegment segment = new FlightSegment("IB", "Iberia", "IB3210", "MAD", "BCN",
                    Instant.parse("2026-06-01T08:00:00Z"), Instant.parse("2026-06-01T09:15:00Z"));
            return new SearchFlights(
                    List.of(
                            FakeFlightProvider.returning(ProviderId.ALPHA, List.of(new ProviderOffer(
                                    ProviderId.ALPHA, "A-1", List.of(segment), new Money(new BigDecimal("100.00"), "EUR")))),
                            FakeFlightProvider.returning(ProviderId.BETA, List.of()),
                            FakeFlightProvider.returning(ProviderId.GAMMA, List.of())),
                    executor, Duration.ofSeconds(2), com.ota.domain.TestPolicies.markup(new Markup(new BigDecimal("5"))), TestValidators.acceptAll(),
                    new FuelSurchargePolicy(directory, blocked, new BigDecimal("45.00")));
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @AfterEach
    void resetBlocklist() {
        BLOCKED.set(Set.of());
    }

    @Test
    void blockedOriginPricesTheSameItineraryExactly45Higher() throws Exception {
        String without = body();
        BLOCKED.set(Set.of("ES"));
        String with = body();

        BigDecimal priceWithout = new BigDecimal(JsonPath.<Number>read(without, "$.offers[0].price.amount").toString());
        BigDecimal priceWith = new BigDecimal(JsonPath.<Number>read(with, "$.offers[0].price.amount").toString());
        assertThat(priceWithout).isEqualByComparingTo("105.00");
        assertThat(priceWith.subtract(priceWithout)).isEqualByComparingTo("45.00");
        assertThat(JsonPath.<String>read(with, "$.offers[0].itineraryId"))
                .isEqualTo(JsonPath.<String>read(without, "$.offers[0].itineraryId"));
    }

    @Test
    void offerJsonHasNoSurchargeField() throws Exception {
        BLOCKED.set(Set.of("ES"));
        String body = body();

        assertThat(body).doesNotContain("surcharge");
        assertThat(JsonPath.<java.util.Map<String, Object>>read(body, "$.offers[0]")).doesNotContainKey("surcharge");
    }

    @Test
    void maxPriceEqualToThePriceWithSurchargeIncludesTheItinerary() throws Exception {
        BLOCKED.set(Set.of("ES"));

        mockMvc.perform(search().param("maxPrice", "150.00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offers.length()").value(1));
    }

    @Test
    void maxPriceOneCentBelowThePriceWithSurchargeExcludesTheItinerary() throws Exception {
        BLOCKED.set(Set.of("ES"));

        mockMvc.perform(search().param("maxPrice", "149.99"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offers.length()").value(0));
    }

    private String body() throws Exception {
        return mockMvc.perform(search()).andExpect(status().isOk())
                .andExpect(jsonPath("$.offers.length()").value(1))
                .andReturn().getResponse().getContentAsString();
    }

    private static MockHttpServletRequestBuilder search() {
        return get(PATH).param("origin", "MAD").param("destination", "BCN").param("date", "2026-06-01");
    }
}
