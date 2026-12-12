package com.ota.mock.infrastructure.config;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.ota.mock.domain.CatalogueGenerator;
import com.ota.mock.domain.CatalogueWindow;
import com.ota.mock.domain.DailyVolume;
import com.ota.mock.domain.FaultPolicy;
import com.ota.mock.domain.FlightCatalogue;
import com.ota.mock.domain.FlightSearch;
import com.ota.mock.domain.ProviderId;
import com.ota.mock.infrastructure.FaultInjector;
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
    private static final String MIN_LATENCY_VAR = "MOCK_MIN_LATENCY_MS";
    private static final String MAX_LATENCY_VAR = "MOCK_MAX_LATENCY_MS";
    private static final String PERCENT_VAR = "MOCK_FAILURE_PERCENT";
    private static final String FAULT_SEED_VAR = "MOCK_FAULT_SEED";
    private static final Logger LOG = LoggerFactory.getLogger(MockConfiguration.class);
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
        DailyVolume volume = parseVolume(properties.minItinerariesPerDay(), properties.maxItinerariesPerDay());
        return CatalogueGenerator.generate(seed, window, volume);
    }

    @Bean
    FlightSearch flightSearch(FlightCatalogue catalogue) {
        return new FlightSearch(catalogue);
    }

    @Bean
    FaultPolicy faultPolicy(MockProperties properties) {
        FaultPolicy policy = parseFaultPolicy(properties.minLatencyMs(), properties.maxLatencyMs(),
                properties.failurePercent(), properties.faultSeed());
        LOG.info("Fault injection: latency {} to {} ms, failure {}%, fault seed {}",
                policy.minLatencyMillis(), policy.maxLatencyMillis(),
                policy.failurePercent().toPlainString(), policy.seed());
        return policy;
    }

    @Bean
    FaultInjector faultInjector(FaultPolicy policy) {
        return new FaultInjector(policy, Thread::sleep);
    }

    static FaultPolicy parseFaultPolicy(String minLatency, String maxLatency, String failurePercent, String faultSeed) {
        long min = isBlank(minLatency) ? 0 : parseLong(MIN_LATENCY_VAR, minLatency);
        long max = isBlank(maxLatency) ? 0 : parseLong(MAX_LATENCY_VAR, maxLatency);
        if (min < 0) {
            throw new IllegalStateException(MIN_LATENCY_VAR + " must be at least 0 but was '" + minLatency + "'");
        }
        if (max < min) {
            throw new IllegalStateException(MAX_LATENCY_VAR + " must not be lower than " + MIN_LATENCY_VAR
                    + " but " + MAX_LATENCY_VAR + " was '" + max + "' and " + MIN_LATENCY_VAR + " was '" + min + "'");
        }
        if (max > FaultPolicy.MAX_LATENCY_MILLIS) {
            throw new IllegalStateException(MAX_LATENCY_VAR + " must not exceed " + FaultPolicy.MAX_LATENCY_MILLIS
                    + " but was '" + maxLatency + "'");
        }
        BigDecimal percent = parsePercent(failurePercent);
        long seed = isBlank(faultSeed) ? DEFAULT_SEED : parseLong(FAULT_SEED_VAR, faultSeed);
        return new FaultPolicy(min, max, percent, seed);
    }

    private static BigDecimal parsePercent(String value) {
        if (isBlank(value)) {
            return BigDecimal.ZERO;
        }
        BigDecimal percent;
        try {
            percent = new BigDecimal(value.trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException(PERCENT_VAR + " must be a number but was '" + value + "'", e);
        }
        if (percent.signum() < 0 || percent.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new IllegalStateException(PERCENT_VAR + " must be between 0 and 100 but was '" + value + "'");
        }
        return percent;
    }

    private static long parseLong(String variable, String value) {
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException(variable + " must be an integer but was '" + value + "'", e);
        }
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

    static DailyVolume parseVolume(String min, String max) {
        if (isBlank(min) && isBlank(max)) {
            throw new IllegalStateException(MIN_VAR + " and " + MAX_VAR + " are required");
        }
        if (isBlank(max)) {
            throw new IllegalStateException(MAX_VAR + " is required");
        }
        if (isBlank(min)) {
            throw new IllegalStateException(MIN_VAR + " is required");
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
        return new DailyVolume(minCount, maxCount);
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
