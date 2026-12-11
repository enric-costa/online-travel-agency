package com.ota.infrastructure.web;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.ota.domain.FlightSearch;

class SearchRequestParserTest {

    private static final String VALID_DATE = "2030-06-15";

    private static List<ParameterError> errorsOf(String origin, String destination, String date) {
        try {
            SearchRequestParser.parse(origin, destination, date);
        } catch (InvalidSearchRequestException e) {
            return e.errors();
        }
        throw new AssertionError("Expected InvalidSearchRequestException");
    }

    private static void assertSingleError(List<ParameterError> errors, String parameter, String code) {
        assertThat(errors).hasSize(1);
        assertThat(errors.get(0).parameter()).isEqualTo(parameter);
        assertThat(errors.get(0).code()).isEqualTo(code);
        assertThat(errors.get(0).message()).isNotBlank();
    }

    @Test
    void validRequestBuildsFlightSearch() {
        FlightSearch search = SearchRequestParser.parse("MAD", "LHR", VALID_DATE);

        assertThat(search).isEqualTo(new FlightSearch("MAD", "LHR", LocalDate.of(2030, 6, 15)));
    }

    @Test
    void lowerCaseCodesAreNormalisedToUpperCase() {
        FlightSearch search = SearchRequestParser.parse("mad", "lhr", VALID_DATE);

        assertThat(search.origin()).isEqualTo("MAD");
        assertThat(search.destination()).isEqualTo("LHR");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void missingOrBlankOriginIsMissingParameter(String origin) {
        assertSingleError(errorsOf(origin, "LHR", VALID_DATE), "origin", "MISSING_PARAMETER");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void missingOrBlankDestinationIsMissingParameter(String destination) {
        assertSingleError(errorsOf("MAD", destination, VALID_DATE), "destination", "MISSING_PARAMETER");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void missingOrBlankDateIsMissingParameter(String date) {
        assertSingleError(errorsOf("MAD", "LHR", date), "date", "MISSING_PARAMETER");
    }

    @ParameterizedTest
    @ValueSource(strings = {"MA", "MADR", "M4D", "123", "M-D", "MA "})
    void malformedAirportCodesAreInvalid(String code) {
        assertSingleError(errorsOf(code, "LHR", VALID_DATE), "origin", "INVALID_AIRPORT_CODE");
        assertSingleError(errorsOf("MAD", code, VALID_DATE), "destination", "INVALID_AIRPORT_CODE");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-02-30", "2026-13-01", "+12345-01-01", "2026-6-1", "not-a-date", "2026/06/01"})
    void invalidDatesAreRejected(String date) {
        assertSingleError(errorsOf("MAD", "LHR", date), "date", "INVALID_DATE");
    }

    @Test
    void equalCodesInDifferentCaseAreSameAsOrigin() {
        assertSingleError(errorsOf("mad", "MAD", VALID_DATE), "destination", "SAME_AS_ORIGIN");
    }

    @Test
    void severalInvalidParametersAreReportedTogether() {
        List<ParameterError> errors = errorsOf("MA", null, "2026-02-30");

        assertThat(errors).extracting(ParameterError::parameter, ParameterError::code)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("origin", "INVALID_AIRPORT_CODE"),
                        org.assertj.core.groups.Tuple.tuple("destination", "MISSING_PARAMETER"),
                        org.assertj.core.groups.Tuple.tuple("date", "INVALID_DATE"));
    }

    @Test
    void sameAsOriginIsNotReportedWhenAnAirportCodeIsInvalid() {
        List<ParameterError> errors = errorsOf("MA", "MA", VALID_DATE);

        assertThat(errors).extracting(ParameterError::code).doesNotContain("SAME_AS_ORIGIN");
    }
}
