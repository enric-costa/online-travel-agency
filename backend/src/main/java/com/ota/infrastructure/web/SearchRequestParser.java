package com.ota.infrastructure.web;

import com.ota.domain.FlightSearch;
import com.ota.domain.OfferFilter;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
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

    static final String INVALID_MAX_PRICE = "INVALID_MAX_PRICE";
    static final String INVALID_CARRIER = "INVALID_CARRIER";
    static final int MAX_CARRIERS = 10;
    private static final Pattern MAX_PRICE = Pattern.compile("\\d{1,10}(\\.\\d{1,2})?");
    private static final Pattern CARRIER = Pattern.compile("[A-Za-z0-9]{1,3}");
    private static final Pattern AIRPORT = Pattern.compile("[A-Za-z]{3}");
    private static final Pattern DATE_SHAPE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    /** The validated search and the filter applied when reading its offers. */
    record ParsedSearch(FlightSearch search, OfferFilter filter) {
    }

    private SearchRequestParser() {
    }

    static ParsedSearch parse(String origin, String destination, String date, String maxPrice,
            List<String> carriers) {
        List<ParameterError> errors = new ArrayList<>();

        boolean originValid = airportError("origin", origin).map(errors::add).isEmpty();
        boolean destinationValid = airportError("destination", destination).map(errors::add).isEmpty();
        Optional<LocalDate> departure = parseDate(date, errors);

        Optional<Optional<BigDecimal>> price = parseMaxPrice(maxPrice, errors);
        Optional<Set<String>> carrierCodes = parseCarriers(carriers, errors);
        if (originValid && destinationValid && origin.equalsIgnoreCase(destination)) {
            errors.add(new ParameterError("destination", SAME_AS_ORIGIN,
                    "origin and destination must differ"));
        }

        if (!errors.isEmpty()) {
            throw new InvalidSearchRequestException(errors);
        }
        return new ParsedSearch(new FlightSearch(origin, destination, departure.orElseThrow()),
                new OfferFilter(price.orElseThrow(), carrierCodes.orElseThrow()));
    }

    /** Empty result means invalid; an inner empty means the parameter was absent. */
    private static Optional<Optional<BigDecimal>> parseMaxPrice(String value, List<ParameterError> errors) {
        if (value == null) {
            return Optional.of(Optional.empty());
        }
        if (!MAX_PRICE.matcher(value).matches()) {
            errors.add(new ParameterError("maxPrice", INVALID_MAX_PRICE,
                    "maxPrice must be a non-negative amount with at most two decimals"));
            return Optional.empty();
        }
        return Optional.of(Optional.of(new BigDecimal(value)));
    }

    private static Optional<Set<String>> parseCarriers(List<String> values, List<ParameterError> errors) {
        if (values == null) {
            return Optional.of(Set.of());
        }
        boolean allValid = values.stream().allMatch(v -> v != null && CARRIER.matcher(v).matches());
        Set<String> codes = allValid
                ? new TreeSet<>(values.stream().map(v -> v.toUpperCase(Locale.ROOT)).toList())
                : Set.of();
        if (!allValid || codes.size() > MAX_CARRIERS) {
            errors.add(new ParameterError("carrier", INVALID_CARRIER,
                    "carrier must be one to " + MAX_CARRIERS
                            + " distinct codes of one to three letters or digits"));
            return Optional.empty();
        }
        return Optional.of(codes);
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
