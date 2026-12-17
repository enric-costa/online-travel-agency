package com.ota.infrastructure.search;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.ota.domain.PagedFlightProviderPort;
import com.ota.domain.SearchFlightsUseCase;

/** Composition point of the {@link SearchFlightsUseCase}: it gets the Postgres-cached provider. */
@Configuration(proxyBeanMethods = false)
public class SearchConfiguration {

    @Bean
    SearchFlightsUseCase searchFlights(PagedFlightProviderPort flightProvider) {
        return new SearchFlightsUseCase(flightProvider);
    }
}
