package com.ota.domain;

import java.util.Objects;
import java.util.Optional;

/**
 * A provider payload could not be turned into offers.
 */
public class ProviderParsingException extends RuntimeException {

    private final ProviderId provider;
    private final String location;

    /**
     * @param location where the problem was found (offer reference, line number or element path), may be null
     */
    public ProviderParsingException(ProviderId provider, String location, String message, Throwable cause) {
        super(message, cause);
        this.provider = Objects.requireNonNull(provider, "provider");
        this.location = location;
    }

    public ProviderId provider() {
        return provider;
    }

    public Optional<String> location() {
        return Optional.ofNullable(location);
    }
}
