package com.ota.mock.infrastructure.config;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.ota.mock.domain.ProviderId;
import com.ota.mock.infrastructure.config.MockConfiguration.OutputFormat;

class MockConfigurationTest {

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  "})
    void missingProviderIdIsRejected(String value) {
        assertThatThrownBy(() -> MockConfiguration.parseProviderId(value))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MOCK_PROVIDER_ID");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  "})
    void missingFormatIsRejected(String value) {
        assertThatThrownBy(() -> MockConfiguration.parseFormat(value))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MOCK_FORMAT");
    }

    @Test
    void invalidFormatMessageListsAcceptedValues() {
        assertThatThrownBy(() -> MockConfiguration.parseFormat("yaml"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JSON")
                .hasMessageContaining("XML")
                .hasMessageContaining("CSV")
                .hasMessageContaining("yaml");
    }

    @Test
    void missingSeedDefaultsTo42() {
        assertThat(MockConfiguration.parseSeed(null)).isEqualTo(42L);
        assertThat(MockConfiguration.parseSeed("")).isEqualTo(42L);
    }

    @Test
    void explicitSeedIsParsed() {
        assertThat(MockConfiguration.parseSeed("7")).isEqualTo(7L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"JSON", "json", " Json "})
    void jsonIsAccepted(String value) {
        assertThat(MockConfiguration.parseFormat(value)).isEqualTo(OutputFormat.JSON);
    }

    @ParameterizedTest
    @ValueSource(strings = {"XML", "xml"})
    void xmlIsAccepted(String value) {
        assertThat(MockConfiguration.parseFormat(value)).isEqualTo(OutputFormat.XML);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CSV", "csv"})
    void csvIsAccepted(String value) {
        assertThat(MockConfiguration.parseFormat(value)).isEqualTo(OutputFormat.CSV);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  "})
    void missingStartDateDefaultsTo2026_01_01(String value) {
        assertThat(MockConfiguration.parseStartDate(value)).isEqualTo(LocalDate.of(2026, 1, 1));
    }

    @Test
    void explicitStartDateIsParsed() {
        assertThat(MockConfiguration.parseStartDate("2026-03-15")).isEqualTo(LocalDate.of(2026, 3, 15));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-13-01", "tomorrow"})
    void invalidStartDateIsRejectedNamingVariableAndValue(String value) {
        assertThatThrownBy(() -> MockConfiguration.parseStartDate(value))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MOCK_START_DATE")
                .hasMessageContaining(value);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  "})
    void missingDaysDefaultsTo7(String value) {
        assertThat(MockConfiguration.parseDays(value)).isEqualTo(7);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "31"})
    void boundaryDaysAreAccepted(String value) {
        assertThat(MockConfiguration.parseDays(value)).isEqualTo(Integer.parseInt(value));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "32", "abc"})
    void invalidDaysAreRejectedNamingVariable(String value) {
        assertThatThrownBy(() -> MockConfiguration.parseDays(value))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MOCK_DAYS")
                .hasMessageContaining(value);
    }

    @Test
    void validProviderIdIsAccepted() {
        assertThat(MockConfiguration.parseProviderId("alpha")).isEqualTo(ProviderId.ALPHA);
    }
}
