package com.ota.infrastructure.provider;

import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;

import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

import com.ota.domain.FlightProvider;
import com.ota.domain.FlightSearch;
import com.ota.domain.ProviderCommunicationException;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;

/**
 * Generic HTTP adapter for a flight provider: it performs the request and delegates the body to
 * the provider's {@link ProviderPayloadParser}. It does not retry, and it lets
 * {@link com.ota.domain.ProviderParsingException} propagate untouched.
 */
public final class HttpFlightProvider implements FlightProvider {

    private final ProviderPayloadParser parser;
    private final ProviderHttpApi api;

    public HttpFlightProvider(ProviderPayloadParser parser, ProviderHttpApi api) {
        this.parser = Objects.requireNonNull(parser, "parser");
        this.api = Objects.requireNonNull(api, "api");
    }

    @Override
    public ProviderId id() {
        return parser.providerId();
    }

    @Override
    public List<ProviderOffer> search(FlightSearch search) {
        String body = fetch(search);
        // An empty response body reaches us as null; parsers treat it as an empty payload to be rejected.
        return parser.parse(body == null ? "" : body);
    }

    private String fetch(FlightSearch search) {
        try {
            return api.itineraries(search.origin(), search.destination(), search.date().toString());
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            throw new ProviderCommunicationException(id(), OptionalInt.of(status),
                    "Provider %s answered with HTTP status %d".formatted(id(), status), e);
        } catch (ResourceAccessException e) {
            throw new ProviderCommunicationException(id(), OptionalInt.empty(),
                    "Provider %s could not be reached: %s".formatted(id(), e.getMessage()), e);
        }
    }
}
