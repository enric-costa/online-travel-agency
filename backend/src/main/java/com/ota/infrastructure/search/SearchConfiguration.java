package com.ota.infrastructure.search;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.ota.domain.AirportDirectory;
import com.ota.domain.BlockedCountries;
import com.ota.domain.CarrierDirectory;
import com.ota.domain.FlightProvider;
import com.ota.domain.FuelSurchargePolicy;
import com.ota.domain.ItineraryValidator;
import com.ota.domain.LayoverPolicy;
import com.ota.domain.Markup;
import com.ota.domain.MarkupPolicy;
import com.ota.domain.SearchFlights;
import com.ota.infrastructure.reference.ClasspathAirportDirectory;
import com.ota.infrastructure.reference.ClasspathCarrierDirectory;
import com.ota.infrastructure.reference.PropertiesBlockedCountries;

/**
 * Composition point of the {@link SearchFlights} use case. Owns the executor that runs provider
 * calls: one named virtual thread per call, closed when the application context closes.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({SearchProperties.class, PricingProperties.class, ValidationProperties.class})
public class SearchConfiguration {

    @Bean(destroyMethod = "close")
    ExecutorService providerCallExecutor() {
        return Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("provider-call-", 0).factory());
    }

    @Bean
    SearchFlights searchFlights(
            List<FlightProvider> providers, ExecutorService providerCallExecutor,
            SearchProperties properties, PricingProperties pricing, ValidationProperties validation,
            FuelSurchargePolicy fuelSurchargePolicy, MarkupPolicy markupPolicy) {
        Duration timeout = validated("search.provider-timeout", properties.providerTimeout());
        List<FlightProvider> ordered = providers.stream()
                .sorted(Comparator.comparing(FlightProvider::id))
                .toList();
        return new SearchFlights(ordered, providerCallExecutor, timeout, markupPolicy,
                ItineraryValidator.standard(layoverPolicy(validation.minLayover(), validation.maxLayover())),
                fuelSurchargePolicy, maxInMemoryOffers(properties.maxInMemoryOffers()));
    }

    static long maxInMemoryOffers(long value) {
        if (value < 1) {
            throw new IllegalStateException("search.max-in-memory-offers must be positive but was '" + value + "'");
        }
        return value;
    }

    static LayoverPolicy layoverPolicy(Duration min, Duration max) {
        String minSetting = "validation.min-layover";
        String maxSetting = "validation.max-layover";
        if (min == null) {
            throw new IllegalStateException(minSetting + " must be set to a duration of zero or more but was missing");
        }
        if (max == null) {
            throw new IllegalStateException(maxSetting + " must be set to a positive duration but was missing");
        }
        if (min.isNegative()) {
            throw new IllegalStateException(
                    minSetting + " must not be negative but was '" + min + "'");
        }
        if (max.isZero() || max.isNegative()) {
            throw new IllegalStateException(
                    maxSetting + " must be a positive duration but was '" + max + "'");
        }
        try {
            return new LayoverPolicy(min, max);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(
                    maxSetting + " '" + max + "' must not be shorter than " + minSetting + " '" + min + "'", e);
        }
    }

    static Markup markup(String setting, BigDecimal percent) {
        if (percent == null) {
            throw new IllegalStateException(setting + " must be set to a number between 0 and 100 but was missing");
        }
        try {
            return new Markup(percent);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(
                    setting + " must be between 0 and 100 but was '" + percent.toPlainString() + "'", e);
        }
    }

    static BlockedCountries blockedCountries(List<String> configured) {
        String setting = "pricing.fuel-surcharge.blocked-countries";
        try {
            return new PropertiesBlockedCountries(configured);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(setting + " must contain ISO 3166-1 alpha-2 country codes but was '"
                    + configured + "': " + e.getMessage(), e);
        }
    }

    static BigDecimal surchargeAmount(BigDecimal amount) {
        String setting = "pricing.fuel-surcharge.amount";
        if (amount == null) {
            throw new IllegalStateException(
                    setting + " must be set to a non-negative amount with at most 2 decimals but was missing");
        }
        if (amount.signum() < 0 || amount.stripTrailingZeros().scale() > 2) {
            throw new IllegalStateException(setting
                    + " must be a non-negative amount with at most 2 decimals but was '"
                    + amount.toPlainString() + "'");
        }
        return amount;
    }

    @Bean
    AirportDirectory airportDirectory() {
        return new ClasspathAirportDirectory("reference/airports.csv");
    }

    @Bean
    CarrierDirectory carrierDirectory() {
        return new ClasspathCarrierDirectory("reference/carriers.csv");
    }

    @Bean
    MarkupPolicy markupPolicy(PricingProperties pricing, CarrierDirectory carrierDirectory) {
        return new MarkupPolicy(
                markup("pricing.markup-percent", pricing.markupPercent()),
                markup("pricing.budget-markup-percent", pricing.budgetMarkupPercent()),
                carrierDirectory);
    }

    @Bean
    BlockedCountries fuelSurchargeBlockedCountries(PricingProperties pricing) {
        return blockedCountries(pricing.fuelSurcharge().blockedCountries());
    }

    @Bean
    FuelSurchargePolicy fuelSurchargePolicy(
            AirportDirectory airportDirectory, BlockedCountries fuelSurchargeBlockedCountries,
            PricingProperties pricing) {
        return new FuelSurchargePolicy(airportDirectory, fuelSurchargeBlockedCountries,
                surchargeAmount(pricing.fuelSurcharge().amount()));
    }

    static Duration validated(String setting, Duration value) {
        if (value == null) {
            throw new IllegalStateException(setting + " must be set to a positive duration but was missing");
        }
        if (value.isZero() || value.isNegative()) {
            throw new IllegalStateException(setting + " must be a positive duration but was '" + value + "'");
        }
        return value;
    }
}
