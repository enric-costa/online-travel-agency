package com.ota.mock.infrastructure.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.xpath;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * A mock started with one itinerary per day over one day, set as the environment variables would, returns exactly
 * one itinerary for a request without filters, in each of the three formats.
 *
 * <p><b>Validates: Requirements 2.3, 3.4</b>
 */
class SingleItineraryEndpointTest {

    private static final String MIN = "mock.min-itineraries-per-day=1";
    private static final String MAX = "mock.max-itineraries-per-day=1";
    private static final String DAYS = "mock.days=1";

    @Nested
    @SpringBootTest(properties = {"mock.provider-id=ALPHA", "mock.format=JSON", "mock.seed=42", MIN, MAX, DAYS})
    @AutoConfigureMockMvc
    class Json {
        @Autowired
        MockMvc mockMvc;

        @Test
        void returnsExactlyOneItinerary() throws Exception {
            mockMvc.perform(get("/itineraries"))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                    .andExpect(jsonPath("$.length()").value(1));
        }
    }

    @Nested
    @SpringBootTest(properties = {"mock.provider-id=BETA", "mock.format=XML", "mock.seed=42", MIN, MAX, DAYS})
    @AutoConfigureMockMvc
    class Xml {
        @Autowired
        MockMvc mockMvc;

        @Test
        void returnsExactlyOneItinerary() throws Exception {
            mockMvc.perform(get("/itineraries"))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_XML))
                    .andExpect(xpath("count(/FlightSearchResponse/Results/Result)").number(1.0));
        }
    }

    @Nested
    @SpringBootTest(properties = {"mock.provider-id=GAMMA", "mock.format=CSV", "mock.seed=42", MIN, MAX, DAYS})
    @AutoConfigureMockMvc
    class Csv {
        @Autowired
        MockMvc mockMvc;

        @Test
        void returnsExactlyOneItinerary() throws Exception {
            String body = mockMvc.perform(get("/itineraries"))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.parseMediaType("text/csv")))
                    .andReturn().getResponse().getContentAsString();
            // header line plus one record per itinerary
            assertEquals(2, body.lines().count(), body);
        }
    }
}
