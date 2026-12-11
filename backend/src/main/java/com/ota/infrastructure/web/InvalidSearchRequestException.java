package com.ota.infrastructure.web;

import java.util.List;

/**
 * Thrown when a search request has one or more invalid parameters. Carries every error found.
 */
final class InvalidSearchRequestException extends RuntimeException {

    private final transient List<ParameterError> errors;

    InvalidSearchRequestException(List<ParameterError> errors) {
        super("Invalid search request");
        this.errors = List.copyOf(errors);
    }

    List<ParameterError> errors() {
        return errors;
    }
}
