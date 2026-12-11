package com.ota.mock.infrastructure.config;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.ota.mock.domain.CatalogueGenerator;
import com.ota.mock.domain.CatalogueWindow;
import com.ota.mock.domain.FlightCatalogue;
import com.ota.mock.domain.FlightSearch;
import com.ota.mock.domain.ProviderId;
import com.ota.mock.infrastructure.format.CsvFlightWriter;
import com.ota.mock.infrastructure.format.FlightFormatWriter;
import com.ota.mock.infrastructure.format.JsonFlightWriter;
import com.ota.mock.infrastructure.format.XmlFlightWriter;

/**
 * Composition root: validates the environment-driven settings, generates the catalogue once
 * and wires the search and the selected Format Writer. Invalid settings fail startup.
 */
@Configuration
@EnableConfigurationProperties(MockProperties.class)
public class MockConfiguration {

    static final long DEFAULT_SEED = 42L;
    static final LocalDate DEFAULT_START_DATE = LocalDate.of(2026, 1, 1);
    static final int DEFAULT_DAYS = 7;

    /** Output formats a provider can serve, each bound to its writer. */
    enum OutputFormat {
        JSON, XML, CSV;

        FlightFormatWriter writer() {
            return switch (this) {
                case JSON -> new JsonFlightWriter();
                case XML -> new XmlFlightWriter();
                case CSV -> new CsvFlightWriter();
            };
        }
    }

    @Bean
    ProviderId providerId(MockProperties properties) {
        return parseProviderId(properties.providerId());
    }

    @Bean
    FlightFormatWriter flightFormatWriter(MockProperties properties) {
        return parseFormat(properties.format()).writer();
    }

    @Bean
    FlightCatalogue flightCatalogue(MockProperties properties) {
        return CatalogueGenerator.generate(parseSeed(properties.seed()),
                new CatalogueWindow(parseStartDate(properties.startDate()), parseDays(properties.days())));
    }

    @Bean
    FlightSearch flightSearch(FlightCatalogue catalogue) {
        return new FlightSearch(catalogue);
    }

    static ProviderId parseProviderId(String value) {
        if (isBlank(value)) {
            throw new IllegalStateException("MOCK_PROVIDER_ID is required (ALPHA, BETA or GAMMA)");
        }
        String normalised = value.trim().toUpperCase(Locale.ROOT);
        return Arrays.stream(ProviderId.values())
                .filter(id -> id.name().equals(normalised))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "MOCK_PROVIDER_ID must be one of " + names(ProviderId.values()) + " but was '" + value + "'"));
    }

    static OutputFormat parseFormat(String value) {
        if (isBlank(value)) {
            throw new IllegalStateException("MOCK_FORMAT is required");
        }
        String normalised = value.trim().toUpperCase(Locale.ROOT);
        return Arrays.stream(OutputFormat.values())
                .filter(format -> format.name().equals(normalised))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "MOCK_FORMAT must be one of " + names(OutputFormat.values()) + " but was '" + value + "'"));
    }

    static long parseSeed(String value) {
        if (isBlank(value)) {
            return DEFAULT_SEED;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException("MOCK_SEED must be an integer but was '" + value + "'", e);
        }
    }

    static LocalDate parseStartDate(String value) {
        if (isBlank(value)) {
            return DEFAULT_START_DATE;
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException e) {
            throw new IllegalStateException("MOCK_START_DATE must be an ISO-8601 date but was '" + value + "'", e);
        }
    }

    static int parseDays(String value) {
        if (isBlank(value)) {
            return DEFAULT_DAYS;
        }
        try {
            int days = Integer.parseInt(value.trim());
            if (days >= CatalogueWindow.MIN_DAYS && days <= CatalogueWindow.MAX_DAYS) {
                return days;
            }
        } catch (NumberFormatException e) {
            // falls through to the shared failure below
        }
        throw new IllegalStateException(
                "MOCK_DAYS must be an integer between " + CatalogueWindow.MIN_DAYS + " and "
                        + CatalogueWindow.MAX_DAYS + " but was '" + value + "'");
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).collect(Collectors.joining(", "));
    }
}
