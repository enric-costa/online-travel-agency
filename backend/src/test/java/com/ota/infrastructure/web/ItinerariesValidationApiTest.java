package com.ota.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import com.ota.domain.FakeFlightProvider;
import com.ota.domain.FlightSegment;
import com.ota.domain.ItineraryValidator;
import com.ota.domain.LayoverPolicy;
import com.ota.domain.Markup;
import com.ota.domain.Money;
import com.ota.domain.ProviderCommunicationException;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.RuleName;
import com.ota.domain.SearchFlights;

/**
 * Exercises the itineraries endpoint with the real {@link SearchFlights} and the standard
 * {@link ItineraryValidator} over fake providers. Rejected offers must be absent while the
 * response shape, the error format and the provider statuses stay as before spec 008.
 */
@WebMvcTest(ItinerariesController.class)
@Import({ItinerariesValidationApiTest.Config.class, PagingConfiguration.class})
class ItinerariesValidationApiTest {

    private static final String PATH = "/api/itineraries";
    private static final String MIXED_DATE = "2026-06-01";
    private static final String ALL_REJECTED_DATE = "2026-06-02";

    @TestConfiguration
    static class Config {
        @Bean(destroyMethod = "shutdownNow")
        ExecutorService executor() {
            return Executors.newVirtualThreadPerTaskExecutor();
        }

        @Bean
        SearchFlights searchFlights(ExecutorService executor) {
            return new SearchFlights(
                    List.of(
                            FakeFlightProvider.answering(ProviderId.ALPHA, Duration.ZERO, search -> alphaOffers(search.date().toString())),
                            FakeFlightProvider.answering(ProviderId.BETA, Duration.ZERO, search -> betaOffers(search.date().toString())),
                            FakeFlightProvider.throwing(ProviderId.GAMMA, new ProviderCommunicationException(
                                    ProviderId.GAMMA, OptionalInt.empty(), "gamma down", null))),
                    executor, Duration.ofSeconds(2), com.ota.domain.TestPolicies.markup(new Markup(new BigDecimal("5"))),
                    ItineraryValidator.standard(LayoverPolicy.defaults()), com.ota.domain.TestPolicies.noSurcharge());
        }

        private static List<ProviderOffer> alphaOffers(String date) {
            return switch (date) {
                case MIXED_DATE -> List.of(
                        offer(ProviderId.ALPHA, "A-VALID", "100.00", direct("IB3210", "08:00", "09:15")),
                        // short layover: 10 minutes
                        offer(ProviderId.ALPHA, "A-SHORT", "50.00",
                                segment("IB3210", "MAD", "BCN", "10:00", "11:00"),
                                segment("IB3300", "BCN", "PMI", "11:10", "12:00")),
                        // dead leg: arrival equals departure
                        offer(ProviderId.ALPHA, "A-DEAD", "40.00", direct("IB3400", "13:00", "13:00")));
                case ALL_REJECTED_DATE -> List.of(
                        offer(ProviderId.ALPHA, "A-DEAD", "40.00", direct("IB3400", "13:00", "13:00")));
                default -> List.of();
            };
        }

        private static List<ProviderOffer> betaOffers(String date) {
            return switch (date) {
                case MIXED_DATE -> List.of(
                        // same itinerary key as A-VALID, cheaper, but its arrival is before its departure
                        offer(ProviderId.BETA, "B-INVALID-SAME-KEY", "10.00", direct("IB3210", "08:00", "07:00")));
                case ALL_REJECTED_DATE -> List.of(
                        offer(ProviderId.BETA, "B-LONG", "30.00",
                                segment("IB1000", "MAD", "BCN", "06:00", "07:00"),
                                segment("IB1001", "BCN", "PMI", "20:00", "21:00")));
                default -> List.of();
            };
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    void rejectedOffersAreAbsentAndTheValidOfferWinsEvenWhenAnInvalidOneIsCheaper() throws Exception {
        String body = search(MIXED_DATE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offers.length()").value(1))
                .andExpect(jsonPath("$.offers[0].provider").value("ALPHA"))
                .andExpect(jsonPath("$.offers[0].offerId").value("A-VALID"))
                .andExpect(jsonPath("$.offers[0].price.amount").value(105.00))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("A-SHORT").doesNotContain("A-DEAD").doesNotContain("B-INVALID-SAME-KEY");
    }

    @Test
    void responseKeepsItsFieldsAndProviderStatuses() throws Exception {
        search(MIXED_DATE)
                .andExpect(jsonPath("$.offers[0].itineraryId").isNotEmpty())
                .andExpect(jsonPath("$.offers[0].price.currency").value("EUR"))
                .andExpect(jsonPath("$.offers[0].segments.length()").value(1))
                .andExpect(jsonPath("$.offers[0].segments[0].carrierCode").value("IB"))
                .andExpect(jsonPath("$.offers[0].segments[0].carrierName").value("Iberia"))
                .andExpect(jsonPath("$.offers[0].segments[0].flightNumber").value("IB3210"))
                .andExpect(jsonPath("$.offers[0].segments[0].origin").value("MAD"))
                .andExpect(jsonPath("$.offers[0].segments[0].destination").value("BCN"))
                .andExpect(jsonPath("$.offers[0].segments[0].departure").value("2026-06-01T08:00:00Z"))
                .andExpect(jsonPath("$.offers[0].segments[0].arrival").value("2026-06-01T09:15:00Z"))
                .andExpect(jsonPath("$.providers.length()").value(3))
                .andExpect(jsonPath("$.providers[0].provider").value("ALPHA"))
                // an alpha offer was rejected, but its provider is still a success
                .andExpect(jsonPath("$.providers[0].status").value("SUCCESS"))
                .andExpect(jsonPath("$.providers[1].provider").value("BETA"))
                .andExpect(jsonPath("$.providers[1].status").value("SUCCESS"))
                .andExpect(jsonPath("$.providers[2].provider").value("GAMMA"))
                .andExpect(jsonPath("$.providers[2].status").value("FAILED"))
                .andExpect(jsonPath("$.providers[0].elapsedMs").isNumber());
    }

    @Test
    void responseDoesNotExposeRuleNamesOrRejectionCounts() throws Exception {
        for (String date : List.of(MIXED_DATE, ALL_REJECTED_DATE)) {
            String body = search(date).andReturn().getResponse().getContentAsString();
            for (RuleName rule : RuleName.values()) {
                assertThat(body).doesNotContain(rule.name());
            }
            assertThat(body.toLowerCase())
                    .doesNotContain("rejected")
                    .doesNotContain("violation")
                    .doesNotContain("invalid")
                    .doesNotContain("layover");
        }
    }

    @Test
    void searchWhereEveryOfferIsRejectedReturnsEmptyListWithProviderStatuses() throws Exception {
        search(ALL_REJECTED_DATE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offers").isArray())
                .andExpect(jsonPath("$.offers.length()").value(0))
                .andExpect(jsonPath("$.providers.length()").value(3))
                .andExpect(jsonPath("$.providers[0].provider").value("ALPHA"))
                .andExpect(jsonPath("$.providers[0].status").value("SUCCESS"))
                .andExpect(jsonPath("$.providers[1].provider").value("BETA"))
                .andExpect(jsonPath("$.providers[1].status").value("SUCCESS"))
                .andExpect(jsonPath("$.providers[2].provider").value("GAMMA"))
                .andExpect(jsonPath("$.providers[2].status").value("FAILED"));
    }

    @Test
    void invalidRequestKeepsTheProblemDetailErrorFormat() throws Exception {
        mockMvc.perform(get(PATH).param("origin", "MAD").param("destination", "BCN").param("date", "not-a-date"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Invalid search request"))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.errors[0].parameter").value("date"))
                .andExpect(jsonPath("$.errors[0].code").isNotEmpty())
                .andExpect(jsonPath("$.errors[0].message").isNotEmpty())
                .andExpect(jsonPath("$.offers").doesNotExist());
    }

    private org.springframework.test.web.servlet.ResultActions search(String date) throws Exception {
        return mockMvc.perform(get(PATH).param("origin", "MAD").param("destination", "BCN").param("date", date));
    }

    private static List<FlightSegment> direct(String flightNumber, String departure, String arrival) {
        return List.of(segment(flightNumber, "MAD", "BCN", departure, arrival));
    }

    private static ProviderOffer offer(ProviderId provider, String id, String amount, List<FlightSegment> segments) {
        return new ProviderOffer(provider, id, segments, new Money(new BigDecimal(amount), "EUR"));
    }

    private static ProviderOffer offer(ProviderId provider, String id, String amount, FlightSegment... segments) {
        return offer(provider, id, amount, List.of(segments));
    }

    private static FlightSegment segment(String flightNumber, String origin, String destination,
            String departure, String arrival) {
        return new FlightSegment("IB", "Iberia", flightNumber, origin, destination,
                Instant.parse("2026-06-01T" + departure + ":00Z"), Instant.parse("2026-06-01T" + arrival + ":00Z"));
    }
}
