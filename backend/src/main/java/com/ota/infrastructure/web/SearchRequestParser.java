package com.ota.infrastructure.web;

import com.ota.domain.FlightSearch;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Validates the raw query parameters of a search and builds a {@link FlightSearch}.
 * Every rule is applied independently so that all invalid parameters are reported together.
 */
final class SearchRequestParser {

    static final String MISSING_PARAMETER = "MISSING_PARAMETER";
    static final String INVALID_AIRPORT_CODE = "INVALID_AIRPORT_CODE";
    static final String INVALID_DATE = "INVALID_DATE";
    static final String SAME_AS_ORIGIN = "SAME_AS_ORIGIN";

    private static final Pattern AIRPORT = Pattern.compile("[A-Za-z]{3}");
    private static final Pattern DATE_SHAPE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    private SearchRequestParser() {
    }

    static FlightSearch parse(String origin, String destination, String date) {
        List<ParameterError> errors = new ArrayList<>();

        boolean originValid = airportError("origin", origin).map(errors::add).isEmpty();
        boolean destinationValid = airportError("destination", destination).map(errors::add).isEmpty();
        Optional<LocalDate> departure = parseDate(date, errors);

        if (originValid && destinationValid && origin.equalsIgnoreCase(destination)) {
            errors.add(new ParameterError("destination", SAME_AS_ORIGIN,
                    "origin and destination must differ"));
        }

        if (!errors.isEmpty()) {
            throw new InvalidSearchRequestException(errors);
        }
        return new FlightSearch(origin, destination, departure.orElseThrow());
    }

    private static Optional<ParameterError> airportError(String parameter, String value) {
        if (isBlank(value)) {
            return Optional.of(missing(parameter));
        }
        if (!AIRPORT.matcher(value).matches()) {
            return Optional.of(new ParameterError(parameter, INVALID_AIRPORT_CODE,
                    parameter + " must be a three-letter airport code"));
        }
        return Optional.empty();
    }

    private static Optional<LocalDate> parseDate(String value, List<ParameterError> errors) {
        if (isBlank(value)) {
            errors.add(missing("date"));
            return Optional.empty();
        }
        if (DATE_SHAPE.matcher(value).matches()) {
            try {
                return Optional.of(LocalDate.parse(value));
            } catch (DateTimeParseException e) {
                // falls through to the invalid date error below
            }
        }
        errors.add(new ParameterError("date", INVALID_DATE,
                "date must be a real calendar date in yyyy-MM-dd format"));
        return Optional.empty();
    }

    private static ParameterError missing(String parameter) {
        return new ParameterError(parameter, MISSING_PARAMETER, parameter + " is required");
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
