package com.ota.infrastructure.provider;

import java.time.format.DateTimeParseException;
import java.util.function.Supplier;

import com.ota.domain.ProviderId;
import com.ota.domain.ProviderParsingException;

/**
 * Shared error translation for the payload parsers, so that every format reports
 * problems with the same shape: provider id, location, field and offending value.
 */
final class ParsingSupport {

    private final ProviderId provider;

    ParsingSupport(ProviderId provider) {
        this.provider = provider;
    }

    /** A required element, field or attribute is absent. */
    ProviderParsingException missing(String location, String field) {
        return new ProviderParsingException(provider, location,
                "%s payload: missing required %s at %s".formatted(provider, field, describe(location)), null);
    }

    /** A value is present but unusable. */
    ProviderParsingException invalid(String location, String field, String value, Throwable cause) {
        var detail = cause == null || cause.getMessage() == null ? "" : ": " + cause.getMessage();
        return new ProviderParsingException(provider, location,
                "%s payload: invalid %s '%s' at %s%s".formatted(provider, field, value, describe(location), detail),
                cause);
    }

    /** The payload as a whole is not syntactically valid. */
    ProviderParsingException malformed(String location, String reason, Throwable cause) {
        return new ProviderParsingException(provider, location,
                "%s payload: %s%s".formatted(provider, reason, location == null ? "" : " at " + location), cause);
    }

    /** Returns the value, or fails with a missing-item error when it is null or blank. */
    String require(String value, String location, String field) {
        if (value == null || value.isBlank()) {
            throw missing(location, field);
        }
        return value;
    }

    /** Returns the value, or fails with a missing-item error when it is null. */
    <T> T require(T value, String location, String field) {
        if (value == null) {
            throw missing(location, field);
        }
        return value;
    }

    /**
     * Converts {@code rawValue} with {@code conversion}, translating the usual conversion failures
     * ({@link DateTimeParseException}, {@link NumberFormatException}, {@link IllegalArgumentException},
     * {@link ArithmeticException}) into a parsing error that names the field and the value.
     */
    <T> T convert(String location, String field, String rawValue, Supplier<T> conversion) {
        try {
            return conversion.get();
        } catch (ProviderParsingException e) {
            throw e;
        } catch (DateTimeParseException | IllegalArgumentException | ArithmeticException e) {
            // IllegalArgumentException also covers NumberFormatException.
            throw invalid(location, field, rawValue, e);
        }
    }

    /**
     * Runs a domain construction (segment, money, offer). The domain rejects bad values with
     * {@link IllegalArgumentException}, whose message already names the offending field.
     */
    <T> T build(String location, Supplier<T> construction) {
        try {
            return construction.get();
        } catch (ProviderParsingException e) {
            throw e;
        } catch (IllegalArgumentException | NullPointerException | ArithmeticException e) {
            throw new ProviderParsingException(provider, location,
                    "%s payload: %s at %s".formatted(provider, e.getMessage(), describe(location)), e);
        }
    }

    private static String describe(String location) {
        return location == null ? "unknown location" : location;
    }
}
