package com.ota.infrastructure.reference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class ClasspathAirportDirectoryTest {

    private static final String SHIPPED = "reference/airports.csv";
    private static final String FIXTURES = "reference/airport-fixtures/";
    private static final List<String> MOCK_AIRPORTS =
            List.of("MAD", "BCN", "LHR", "CDG", "AMS", "FRA", "FCO", "LIS", "DUB", "ZRH", "VIE", "CPH");

    @Test
    void shippedFileMapsKnownAirports() {
        ClasspathAirportDirectory directory = new ClasspathAirportDirectory(SHIPPED);

        assertThat(directory.countryOf("LIS")).contains("PT");
        assertThat(directory.countryOf("FCO")).contains("IT");
    }

    @Test
    void shippedFileContainsAllTwelveMockAirports() {
        ClasspathAirportDirectory directory = new ClasspathAirportDirectory(SHIPPED);

        assertThat(MOCK_AIRPORTS).allSatisfy(code -> assertThat(directory.countryOf(code)).isPresent());
    }

    @Test
    void unknownCodeGivesEmptyResult() {
        assertThat(new ClasspathAirportDirectory(SHIPPED).countryOf("XXX")).isEmpty();
    }

    @Test
    void lowerCaseCodeWithWhitespaceIsNormalisedInFileAndLookup() {
        ClasspathAirportDirectory directory = new ClasspathAirportDirectory(FIXTURES + "normalised.csv");

        assertThat(directory.countryOf("LIS")).contains("PT");
        assertThat(directory.countryOf(" fco ")).contains("IT");
    }

    @Test
    void malformedRowFailsWithFileLineAndValue() {
        assertThatThrownBy(() -> new ClasspathAirportDirectory(FIXTURES + "malformed-row.csv"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("malformed-row.csv")
                .hasMessageContaining("line 2")
                .hasMessageContaining("LIS,PT,EXTRA");
    }

    @Test
    void duplicateCodeFailsWithFileLineAndValue() {
        assertThatThrownBy(() -> new ClasspathAirportDirectory(FIXTURES + "duplicate.csv"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("duplicate.csv")
                .hasMessageContaining("line 3")
                .hasMessageContaining("LIS");
    }

    @Test
    void invalidCountryFailsWithFileLineAndValue() {
        assertThatThrownBy(() -> new ClasspathAirportDirectory(FIXTURES + "invalid-country.csv"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("invalid-country.csv")
                .hasMessageContaining("line 2")
                .hasMessageContaining("ZZ");
    }

    @Test
    void blankIataCodeFailsWithFileAndLine() {
        assertThatThrownBy(() -> new ClasspathAirportDirectory(FIXTURES + "blank-iata.csv"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("blank-iata.csv")
                .hasMessageContaining("line 2");
    }

    @Test
    void missingFileFailsNamingTheResource() {
        assertThatThrownBy(() -> new ClasspathAirportDirectory(FIXTURES + "does-not-exist.csv"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("does-not-exist.csv");
    }
}
