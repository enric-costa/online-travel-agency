package com.ota.mock.infrastructure.web;

import com.ota.mock.domain.ProviderId;
import com.ota.mock.infrastructure.format.XmlFlightWriter;
import com.ota.mock.infrastructure.format.FlightFormatWriter;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;

/** Search endpoint scenarios for the BETA provider, which serves XML. */
@SpringBootTest(properties = {"mock.provider-id=BETA", "mock.format=XML", "mock.seed=42",
        "mock.min-itineraries-per-day=10", "mock.max-itineraries-per-day=20"})
@AutoConfigureMockMvc
class XMLEndpointTest extends AbstractProviderEndpointTest {

    @Override
    ProviderId provider() {
        return ProviderId.BETA;
    }

    @Override
    FlightFormatWriter writer() {
        return new XmlFlightWriter();
    }

    @Override
    MediaType expectedContentType() {
        return MediaType.APPLICATION_XML;
    }
}
