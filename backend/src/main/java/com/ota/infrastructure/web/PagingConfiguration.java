package com.ota.infrastructure.web;

import com.ota.domain.FlightSearcher;
import com.ota.domain.PagedFlightSearcher;
import com.ota.domain.UnpagedFlightSearch;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.NoneNestedConditions;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.ConfigurationCondition.ConfigurationPhase;

/**
 * Composition point of paging in the delivery layer. The cursor codec exists in both store modes. When the
 * store is disabled, the live search is adapted to the paged port, with no cursors.
 */
@Configuration(proxyBeanMethods = false)
public class PagingConfiguration {

    @Bean
    CursorCodec cursorCodec(
            @Value("${result-store.cursor-secret:dev-only-change-me-cursor-secret}") String secret) {
        return new CursorCodec(secret);
    }

    @Bean
    @Conditional(StoreDisabled.class)
    PagedFlightSearcher unpagedFlightSearch(FlightSearcher live) {
        return new UnpagedFlightSearch(live);
    }

    /** Exact complement of the enabled condition of {@code ResultStoreConfiguration}. */
    static class StoreDisabled extends NoneNestedConditions {

        StoreDisabled() {
            super(ConfigurationPhase.REGISTER_BEAN);
        }

        @ConditionalOnProperty(name = "result-store.enabled", havingValue = "true")
        static class StoreEnabled {
        }
    }
}
