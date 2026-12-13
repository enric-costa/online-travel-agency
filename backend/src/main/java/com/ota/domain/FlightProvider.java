package com.ota.domain;

import java.util.List;
import java.util.function.Consumer;

/**
 * Port to an external flight provider.
 *
 * <p>Implementations signal failures with {@link ProviderCommunicationException} (the provider
 * could not be reached or answered with an error status) and {@link ProviderParsingException}
 * (the payload could not be understood). They never hide a failure behind an empty list.
 */
public interface FlightProvider {

    ProviderId id();

    /**
     * @return the offers matching the search, or an empty list when nothing matches
     * @throws ProviderCommunicationException if the provider cannot be reached or replies with an error status
     * @throws ProviderParsingException if the provider payload is malformed
     */
    List<ProviderOffer> search(FlightSearch search);

    /**
     * Feeds each offer to the sink as it is read. The default collects {@link #search}; implementations
     * that can read incrementally override it. Failures are signalled as in {@link #search}.
     */
    default void stream(FlightSearch search, Consumer<ProviderOffer> sink) {
        search(search).forEach(sink);
    }
}
