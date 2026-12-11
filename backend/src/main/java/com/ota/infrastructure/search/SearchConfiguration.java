package com.ota.infrastructure.search;

import com.ota.domain.FlightProvider;
import com.ota.domain.Markup;
import com.ota.domain.SearchFlights;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Composition point of the {@link SearchFlights} use case. Owns the executor that runs provider
 * calls: one named virtual thread per call, closed when the application context closes.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({SearchProperties.class, PricingProperties.class})
public class SearchConfiguration {

    @Bean(destroyMethod = "close")
    ExecutorService providerCallExecutor() {
        return Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("provider-call-", 0).factory());
    }

    @Bean
    SearchFlights searchFlights(
            List<FlightProvider> providers, ExecutorService providerCallExecutor,
            SearchProperties properties, PricingProperties pricing) {
        Duration timeout = validated("search.provider-timeout", properties.providerTimeout());
        List<FlightProvider> ordered = providers.stream()
                .sorted(Comparator.comparing(FlightProvider::id))
                .toList();
        return new SearchFlights(ordered, providerCallExecutor, timeout, markup(pricing.markupPercent()));
    }

    static Markup markup(BigDecimal percent) {
        String setting = "pricing.markup-percent";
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
