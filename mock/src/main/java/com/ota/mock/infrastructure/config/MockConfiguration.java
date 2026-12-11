package com.ota.mock.infrastructure.config;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.ota.mock.domain.CatalogueGenerator;
import com.ota.mock.domain.CatalogueWindow;
import com.ota.mock.domain.DailyVolume;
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
    private static final String MIN_VAR = "MOCK_MIN_ITINERARIES_PER_DAY";
    private static final String MAX_VAR = "MOCK_MAX_ITINERARIES_PER_DAY";
    private static final String RANGE = DailyVolume.MIN_COUNT + " to 1,000,000";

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
        long seed = parseSeed(properties.seed());
        CatalogueWindow window = new CatalogueWindow(parseStartDate(properties.startDate()), parseDays(properties.days()));
        return parseVolume(properties.minItinerariesPerDay(), properties.maxItinerariesPerDay())
                .map(volume -> CatalogueGenerator.generate(seed, window, volume))
                .orElseGet(() -> CatalogueGenerator.generate(seed, window));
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

    static Optional<DailyVolume> parseVolume(String min, String max) {
        if (isBlank(min) && isBlank(max)) {
            return Optional.empty();
        }
        if (isBlank(max)) {
            throw new IllegalStateException(MAX_VAR + " is required when " + MIN_VAR + " is set");
        }
        if (isBlank(min)) {
            throw new IllegalStateException(MIN_VAR + " is required when " + MAX_VAR + " is set");
        }
        int minCount = parseCount(MIN_VAR, min);
        int maxCount = parseCount(MAX_VAR, max);
        if (minCount < DailyVolume.MIN_COUNT) {
            throw new IllegalStateException(MIN_VAR + " must be between " + RANGE + " but was '" + min + "'");
        }
        if (maxCount < minCount) {
            throw new IllegalStateException(MAX_VAR + " must not be lower than " + MIN_VAR
                    + " but " + MAX_VAR + " was '" + max + "' and " + MIN_VAR + " was '" + min + "'");
        }
        if (maxCount > DailyVolume.MAX_COUNT) {
            throw new IllegalStateException(MAX_VAR + " must not exceed " + DailyVolume.MAX_COUNT
                    + " but was '" + max + "'");
        }
        return Optional.of(new DailyVolume(minCount, maxCount));
    }

    private static int parseCount(String variable, String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException(variable + " must be an integer but was '" + value + "'", e);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).collect(Collectors.joining(", "));
    }
}
