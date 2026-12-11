package com.ota.domain;

import java.util.Objects;
import java.util.OptionalInt;

/**
 * A provider could not be reached, or answered with an error status.
 */
public class ProviderCommunicationException extends RuntimeException {

    private final ProviderId provider;
    private final OptionalInt httpStatus;

    /**
     * @param httpStatus the HTTP status when the provider answered, empty for I/O failures
     */
    public ProviderCommunicationException(ProviderId provider, OptionalInt httpStatus, String message,
                                          Throwable cause) {
        super(message, cause);
        this.provider = Objects.requireNonNull(provider, "provider");
        this.httpStatus = Objects.requireNonNull(httpStatus, "httpStatus");
    }

    public ProviderId provider() {
        return provider;
    }

    public OptionalInt httpStatus() {
        return httpStatus;
    }
}
