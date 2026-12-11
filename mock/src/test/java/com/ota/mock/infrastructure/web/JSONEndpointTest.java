package com.ota.mock.infrastructure.web;

import com.ota.mock.domain.ProviderId;
import com.ota.mock.infrastructure.format.JsonFlightWriter;
import com.ota.mock.infrastructure.format.FlightFormatWriter;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;

/** Search endpoint scenarios for the ALPHA provider, which serves JSON. */
@SpringBootTest(properties = {"mock.provider-id=ALPHA", "mock.format=JSON", "mock.seed=42",
        "mock.min-itineraries-per-day=10", "mock.max-itineraries-per-day=20"})
@AutoConfigureMockMvc
class JSONEndpointTest extends AbstractProviderEndpointTest {

    @Override
    ProviderId provider() {
        return ProviderId.ALPHA;
    }

    @Override
    FlightFormatWriter writer() {
        return new JsonFlightWriter();
    }

    @Override
    MediaType expectedContentType() {
        return MediaType.APPLICATION_JSON;
    }
}
