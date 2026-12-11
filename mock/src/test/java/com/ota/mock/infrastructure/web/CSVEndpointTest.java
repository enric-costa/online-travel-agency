package com.ota.mock.infrastructure.web;

import com.ota.mock.domain.ProviderId;
import com.ota.mock.infrastructure.format.CsvFlightWriter;
import com.ota.mock.infrastructure.format.FlightFormatWriter;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;

/** Search endpoint scenarios for the GAMMA provider, which serves CSV. */
@SpringBootTest(properties = {"mock.provider-id=GAMMA", "mock.format=CSV", "mock.seed=42",
        "mock.min-itineraries-per-day=10", "mock.max-itineraries-per-day=20"})
@AutoConfigureMockMvc
class CSVEndpointTest extends AbstractProviderEndpointTest {

    @Override
    ProviderId provider() {
        return ProviderId.GAMMA;
    }

    @Override
    FlightFormatWriter writer() {
        return new CsvFlightWriter();
    }

    @Override
    MediaType expectedContentType() {
        return MediaType.parseMediaType("text/csv");
    }
}
