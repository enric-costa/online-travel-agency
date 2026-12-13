package com.ota.infrastructure.provider;

import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.function.Consumer;

import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import com.ota.domain.FlightProvider;
import com.ota.domain.FlightSearch;
import com.ota.domain.ProviderCommunicationException;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;

/**
 * Generic HTTP adapter for a flight provider: it performs the request and hands the response body
 * stream to the provider's {@link ProviderPayloadParser}, so the body is never held whole. It does
 * not retry, and it lets {@link com.ota.domain.ProviderParsingException} propagate untouched.
 *
 * <p>The response is closed when the call ends, including when the calling thread is interrupted
 * by a cancellation, which aborts the transfer.
 */
public final class HttpFlightProvider implements FlightProvider {

    private final ProviderPayloadParser parser;
    private final RestClient client;

    public HttpFlightProvider(ProviderPayloadParser parser, RestClient client) {
        this.parser = Objects.requireNonNull(parser, "parser");
        this.client = Objects.requireNonNull(client, "client");
    }

    @Override
    public ProviderId id() {
        return parser.providerId();
    }

    @Override
    public List<ProviderOffer> search(FlightSearch search) {
        List<ProviderOffer> offers = new ArrayList<>();
        stream(search, offers::add);
        return List.copyOf(offers);
    }

    @Override
    public void stream(FlightSearch search, Consumer<ProviderOffer> sink) {
        try {
            client.get()
                    .uri(uri -> uri.path("/itineraries")
                            .queryParam("origin", search.origin())
                            .queryParam("destination", search.destination())
                            .queryParam("date", search.date().toString())
                            .build())
                    .exchange((request, response) -> {
                        if (!response.getStatusCode().is2xxSuccessful()) {
                            throw new RestClientResponseException("HTTP error status",
                                    response.getStatusCode(), response.getStatusText(),
                                    response.getHeaders(), null, null);
                        }
                        try (InputStream body = response.getBody()) {
                            parser.parse(body, sink);
                        }
                        return null;
                    }, true);
        } catch (RestClientResponseException e) {
            throw statusError(e.getStatusCode().value(), e);
        } catch (ResourceAccessException e) {
            throw unreachable(e.getMessage(), e);
        } catch (UncheckedIOException e) {
            throw unreachable(e.getCause().getMessage(), e);
        }
    }

    private ProviderCommunicationException statusError(int status, Throwable cause) {
        return new ProviderCommunicationException(id(), OptionalInt.of(status),
                "Provider %s answered with HTTP status %d".formatted(id(), status), cause);
    }

    private ProviderCommunicationException unreachable(String reason, Throwable cause) {
        return new ProviderCommunicationException(id(), OptionalInt.empty(),
                "Provider %s could not be reached: %s".formatted(id(), reason), cause);
    }
}
