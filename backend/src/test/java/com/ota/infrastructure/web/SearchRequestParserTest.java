package com.ota.infrastructure.web;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.ota.domain.FlightSearch;
import com.ota.domain.OfferFilter;

class SearchRequestParserTest {

    private static final String VALID_DATE = "2030-06-15";

    private static List<ParameterError> errorsOf(String origin, String destination, String date) {
        try {
            SearchRequestParser.parse(origin, destination, date, null, null);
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
        FlightSearch search = SearchRequestParser.parse("MAD", "LHR", VALID_DATE, null, null).search();

        assertThat(search).isEqualTo(new FlightSearch("MAD", "LHR", LocalDate.of(2030, 6, 15)));
    }

    @Test
    void lowerCaseCodesAreNormalisedToUpperCase() {
        FlightSearch search = SearchRequestParser.parse("mad", "lhr", VALID_DATE, null, null).search();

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

    private static List<ParameterError> filterErrorsOf(String maxPrice, List<String> carriers) {
        try {
            SearchRequestParser.parse("MAD", "LHR", VALID_DATE, maxPrice, carriers);
        } catch (InvalidSearchRequestException e) {
            return e.errors();
        }
        throw new AssertionError("Expected InvalidSearchRequestException");
    }

    @Test
    void absentFiltersGiveTheEmptyFilter() {
        assertThat(SearchRequestParser.parse("MAD", "LHR", VALID_DATE, null, null).filter())
                .isEqualTo(OfferFilter.NONE);
    }

    @Test
    void validFiltersAreNormalised() {
        OfferFilter filter = SearchRequestParser.parse("MAD", "LHR", VALID_DATE, "200.5",
                List.of("ib", "VY", "Ib")).filter();

        assertThat(filter).isEqualTo(new OfferFilter(Optional.of(new BigDecimal("200.50")), Set.of("IB", "VY")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "9999999999.99", "10", "1.5", "0.05"})
    void validMaxPricesAreAccepted(String value) {
        assertThat(SearchRequestParser.parse("MAD", "LHR", VALID_DATE, value, null).filter().maxPrice())
                .contains(new BigDecimal(value).setScale(2));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "-1", "1.234", "abc", "12345678901", "1e3", ".5", "5.", "+5"})
    void invalidMaxPricesAreRejected(String value) {
        assertSingleError(filterErrorsOf(value, null), "maxPrice", "INVALID_MAX_PRICE");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "ABCD", "I-", "I B"})
    void invalidCarrierValuesAreRejected(String value) {
        assertSingleError(filterErrorsOf(null, List.of("IB", value)), "carrier", "INVALID_CARRIER");
    }

    @Test
    void moreThanTenDistinctCarriersAreRejectedButDuplicatesDoNotCount() {
        List<String> eleven = List.of("A1", "A2", "A3", "A4", "A5", "A6", "A7", "A8", "A9", "B1", "B2");
        assertSingleError(filterErrorsOf(null, eleven), "carrier", "INVALID_CARRIER");

        List<String> tenWithRepeats = List.of("A1", "A2", "A3", "A4", "A5", "A6", "A7", "A8", "A9", "B1", "a1");
        assertThat(SearchRequestParser.parse("MAD", "LHR", VALID_DATE, null, tenWithRepeats).filter().carriers())
                .hasSize(10);
    }

    @Test
    void filterErrorsAreReportedWithSearchErrors() {
        try {
            SearchRequestParser.parse("MA", "LHR", VALID_DATE, "x", List.of("TOOLONG"));
            throw new AssertionError("Expected InvalidSearchRequestException");
        } catch (InvalidSearchRequestException e) {
            assertThat(e.errors()).extracting(ParameterError::parameter, ParameterError::code)
                    .containsExactlyInAnyOrder(
                            org.assertj.core.groups.Tuple.tuple("origin", "INVALID_AIRPORT_CODE"),
                            org.assertj.core.groups.Tuple.tuple("maxPrice", "INVALID_MAX_PRICE"),
                            org.assertj.core.groups.Tuple.tuple("carrier", "INVALID_CARRIER"));
        }
    }
}
