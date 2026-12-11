package com.ota.mock.infrastructure.config;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.ota.mock.domain.DailyVolume;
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

    private static final String MIN_VAR = "MOCK_MIN_ITINERARIES_PER_DAY";
    private static final String MAX_VAR = "MOCK_MAX_ITINERARIES_PER_DAY";

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  "})
    void bothMissingNamesBothVariables(String blank) {
        assertThatThrownBy(() -> MockConfiguration.parseVolume(blank, blank))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(MIN_VAR)
                .hasMessageContaining(MAX_VAR);
        assertThatThrownBy(() -> MockConfiguration.parseVolume(null, ""))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(MIN_VAR)
                .hasMessageContaining(MAX_VAR);
    }

    @Test
    void bothSetYieldsDailyVolume() {
        assertThat(MockConfiguration.parseVolume("5", "10")).isEqualTo(new DailyVolume(5, 10));
    }

    @Test
    void paddedValuesAreTrimmed() {
        assertThat(MockConfiguration.parseVolume(" 5 ", "\t10\n")).isEqualTo(new DailyVolume(5, 10));
    }

    @Test
    void onlyMinSetNamesOnlyMissingMax() {
        assertThatThrownBy(() -> MockConfiguration.parseVolume("5", null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(MAX_VAR)
                .hasMessageNotContaining(MIN_VAR);
        assertThatThrownBy(() -> MockConfiguration.parseVolume("5", " "))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(MAX_VAR)
                .hasMessageNotContaining(MIN_VAR);
    }

    @Test
    void onlyMaxSetNamesOnlyMissingMin() {
        assertThatThrownBy(() -> MockConfiguration.parseVolume("", "10"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(MIN_VAR)
                .hasMessageNotContaining(MAX_VAR);
    }

    @Test
    void nonIntegerMinNamesVariableAndValue() {
        assertThatThrownBy(() -> MockConfiguration.parseVolume("abc", "10"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(MIN_VAR)
                .hasMessageContaining("abc");
    }

    @Test
    void nonIntegerMaxNamesVariableAndValue() {
        assertThatThrownBy(() -> MockConfiguration.parseVolume("5", "abc"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(MAX_VAR)
                .hasMessageContaining("abc");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1"})
    void minBelowOneNamesVariableAndRange(String min) {
        assertThatThrownBy(() -> MockConfiguration.parseVolume(min, "10"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(MIN_VAR)
                .hasMessageContaining("1 to 1,000,000")
                .hasMessageContaining(min);
    }

    @Test
    void maxBelowMinNamesBothVariablesAndValues() {
        assertThatThrownBy(() -> MockConfiguration.parseVolume("10", "5"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(MIN_VAR)
                .hasMessageContaining(MAX_VAR)
                .hasMessageContaining("'10'")
                .hasMessageContaining("'5'");
    }

    @Test
    void maxAtCapIsAccepted() {
        assertThat(MockConfiguration.parseVolume("1", "1000000")).isEqualTo(new DailyVolume(1, 1_000_000));
    }

    @Test
    void maxAboveCapNamesVariableAndCap() {
        assertThatThrownBy(() -> MockConfiguration.parseVolume("1", "1000001"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(MAX_VAR)
                .hasMessageContaining("1000000")
                .hasMessageContaining("1000001");
    }

    @Test
    void validProviderIdIsAccepted() {
        assertThat(MockConfiguration.parseProviderId("alpha")).isEqualTo(ProviderId.ALPHA);
    }
}
