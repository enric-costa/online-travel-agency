package com.ota.mock.infrastructure.web;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ota.mock.domain.CatalogueGenerator;
import com.ota.mock.domain.CatalogueItinerary;
import com.ota.mock.domain.CatalogueWindow;
import com.ota.mock.domain.DailyVolume;
import com.ota.mock.domain.FlightCatalogue;
import com.ota.mock.domain.FlightSearch;
import com.ota.mock.domain.ProviderId;
import com.ota.mock.domain.ProviderOffer;
import com.ota.mock.domain.SearchCriteria;
import com.ota.mock.infrastructure.format.FlightFormatWriter;

/**
 * Shared HTTP scenarios for one Output Format. Subclasses start the application with a provider id,
 * format and seed, and say which writer and content type to expect. The expected body is derived from
 * the catalogue of the same seed searched directly, so the HTTP layer is checked against the domain.
 *
 * <p><b>Validates: Requirements 2.2, 2.3, 2.4, 2.5, 2.7, 2.8, 2.9, 5.2, 6.2, 7.2, 8.5, 10.3, 10.4, 10.5, 10.7</b>
 */
abstract class AbstractProviderEndpointTest {

    static final long SEED = 42L;
    private static final LocalDate DATE = LocalDate.of(2026, 1, 3);
    private static final String UNKNOWN_AIRPORT = "ZZZ";

    @Autowired
    MockMvc mockMvc;

    abstract ProviderId provider();

    abstract FlightFormatWriter writer();

    abstract MediaType expectedContentType();

    @Test
    void knownRouteReturnsTheProvidersItinerariesInItsFormat() throws Exception {
        SearchCriteria route = knownRoute();
        List<ProviderOffer> expected = search(route);
        assertFalse(expected.isEmpty(), "the derived route must have offers for " + provider());

        search(route.origin().orElseThrow(), route.destination().orElseThrow(), DATE.toString())
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(expectedContentType()))
                .andExpect(content().string(writer().write(expected)));
    }

    @Test
    void airportCodesAreCaseInsensitive() throws Exception {
        SearchCriteria route = knownRoute();

        search(route.origin().orElseThrow().toLowerCase(), route.destination().orElseThrow().toLowerCase(), DATE.toString())
                .andExpect(status().isOk())
                .andExpect(content().string(writer().write(search(route))));
    }

    @Test
    void unknownRouteReturnsTheEmptyPayloadWith200() throws Exception {
        search(UNKNOWN_AIRPORT, "YYY", DATE.toString())
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(expectedContentType()))
                .andExpect(content().string(writer().write(List.of())));
    }

    @Test
    void invalidParametersReturn400PlainTextNamingTheParameter() throws Exception {
        SearchCriteria route = knownRoute();
        String origin = route.origin().orElseThrow();
        String destination = route.destination().orElseThrow();

        assertBadRequest(search("MA", destination, DATE.toString()), "origin");
        assertBadRequest(search("M4D", destination, DATE.toString()), "origin");
        assertBadRequest(search(origin, "LONDON", DATE.toString()), "destination");
        assertBadRequest(search(origin, destination, "15-03-2026"), "date");
        assertBadRequest(search(origin, destination, "2026-02-30"), "date");
    }

    @Test
    void eachSingleFilterAloneReturnsTheMatchingItineraries() throws Exception {
        SearchCriteria route = knownRoute();
        String origin = route.origin().orElseThrow();
        String destination = route.destination().orElseThrow();

        assertOk(mockMvc.perform(get("/itineraries").param("origin", origin)),
                new SearchCriteria(Optional.of(origin), Optional.empty(), Optional.empty()));
        assertOk(mockMvc.perform(get("/itineraries").param("destination", destination)),
                new SearchCriteria(Optional.empty(), Optional.of(destination), Optional.empty()));
        assertOk(mockMvc.perform(get("/itineraries").param("date", DATE.toString())),
                new SearchCriteria(Optional.empty(), Optional.empty(), Optional.of(DATE)));
    }

    @Test
    void blankFiltersActAsOmitted() throws Exception {
        SearchCriteria route = knownRoute();
        String origin = route.origin().orElseThrow();

        assertOk(mockMvc.perform(get("/itineraries").param("origin", "").param("destination", "").param("date", "")),
                SearchCriteria.any());
        assertOk(mockMvc.perform(get("/itineraries").param("origin", origin).param("destination", "").param("date", "")),
                new SearchCriteria(Optional.of(origin), Optional.empty(), Optional.empty()));
    }

    @Test
    void noFiltersReturnsEveryItineraryTheProviderOffers() throws Exception {
        List<ProviderOffer> expected = search(SearchCriteria.any());
        assertFalse(expected.isEmpty(), "the provider must offer itineraries over the window");

        assertOk(mockMvc.perform(get("/itineraries")), SearchCriteria.any());
    }

    @Test
    void dateOutsideTheCatalogueWindowReturnsTheEmptyPayloadWith200() throws Exception {
        for (String outside : List.of("2025-12-31", "2026-01-08")) {
            mockMvc.perform(get("/itineraries").param("date", outside))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith(expectedContentType()))
                    .andExpect(content().string(writer().write(List.of())));
        }
    }

    @Test
    void malformedValuesStillReturn400WhenOtherFiltersAreOmitted() throws Exception {
        assertBadRequest(mockMvc.perform(get("/itineraries").param("origin", "MA")), "origin");
        assertBadRequest(mockMvc.perform(get("/itineraries").param("destination", "LONDON")), "destination");
        assertBadRequest(mockMvc.perform(get("/itineraries").param("date", "15-03-2026")), "date");
    }

    @Test
    void healthReturns200WithStatusUp() throws Exception {
        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value("UP"));
    }

    private ResultActions search(String origin, String destination, String date) throws Exception {
        return mockMvc.perform(get("/itineraries")
                .param("origin", origin).param("destination", destination).param("date", date));
    }

    private void assertOk(ResultActions result, SearchCriteria criteria) throws Exception {
        result.andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(expectedContentType()))
                .andExpect(content().string(writer().write(search(criteria))));
    }

    private static void assertBadRequest(ResultActions result, String parameter) throws Exception {
        result.andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(parameter)));
    }

    private List<ProviderOffer> search(SearchCriteria criteria) {
        return new FlightSearch(catalogue()).search(provider(), criteria);
    }

    /** First catalogue itinerary this provider offers, as an origin, destination and the fixed date. */
    private SearchCriteria knownRoute() {
        CatalogueItinerary itinerary = catalogue().itineraries().stream()
                .filter(candidate -> candidate.priceByProvider().containsKey(provider()))
                .filter(candidate -> !candidate.segments().isEmpty())
                .filter(candidate -> candidate.departureDate().equals(DATE))
                .findFirst()
                .orElseThrow();
        return new SearchCriteria(Optional.of(itinerary.segments().getFirst().origin()),
                Optional.of(itinerary.segments().getLast().destination()), Optional.of(DATE));
    }

    private static FlightCatalogue catalogue() {
        return CatalogueGenerator.generate(SEED, new CatalogueWindow(LocalDate.of(2026, 1, 1), 7),
                new DailyVolume(10, 20));
    }
}
