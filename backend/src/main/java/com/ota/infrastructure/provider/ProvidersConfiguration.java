package com.ota.infrastructure.provider;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import com.ota.domain.ArrivalAfterDepartureRule;
import com.ota.domain.ContinuousRouteRule;
import com.ota.domain.DeduplicationRule;
import com.ota.domain.DifferentAirportsRule;
import com.ota.domain.FuelSurchargeRule;
import com.ota.domain.Markup;
import com.ota.domain.MarkupRule;
import com.ota.domain.MaximumLayoverRule;
import com.ota.domain.MinimumLayoverRule;
import com.ota.domain.NoOverlappingSegmentsRule;
import com.ota.domain.RuleEngine;
import com.ota.infrastructure.reference.ClasspathAirportDirectory;
import com.ota.infrastructure.reference.ClasspathCarrierDirectory;
import com.ota.infrastructure.reference.PropertiesBlockedCountries;
import com.ota.infrastructure.search.PricingProperties;
import com.ota.infrastructure.search.SearchProperties;

/**
 * Wires one {@link HttpFlightProvider} per provider: a {@link RestClient} on the configured base URL,
 * and the provider's payload parser.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ProvidersProperties.class, SearchProperties.class, PricingProperties.class})
public class ProvidersConfiguration {

    /**
     * Extra time the HTTP client waits beyond the search timeout. The shared search deadline must
     * always fire first so a slow provider is reported TIMED_OUT, not as a communication error from
     * the HTTP read timeout racing it.
     */
    static final Duration HTTP_TIMEOUT_MARGIN = Duration.ofSeconds(2);

    /** Layover bounds of the business rules: 30 minutes to 12 hours, both inclusive. */
    static final Duration MIN_LAYOVER = Duration.ofMinutes(30);
    static final Duration MAX_LAYOVER = Duration.ofHours(12);

    @Bean
    HttpFlightProvider alphaFlightProvider(ProvidersProperties properties, SearchProperties search) {
        String url = validated("providers.alpha-base-url", properties.alphaBaseUrl());
        return new HttpFlightProvider(new AlphaJsonParser(), api(url, search.providerTimeout()));
    }

    @Bean
    HttpFlightProvider betaFlightProvider(ProvidersProperties properties, SearchProperties search) {
        String url = validated("providers.beta-base-url", properties.betaBaseUrl());
        return new HttpFlightProvider(new BetaXmlParser(), api(url, search.providerTimeout()));
    }

    @Bean
    HttpFlightProvider gammaFlightProvider(ProvidersProperties properties, SearchProperties search) {
        String url = validated("providers.gamma-base-url", properties.gammaBaseUrl());
        return new HttpFlightProvider(new GammaCsvParser(), api(url, search.providerTimeout()));
    }

    /** Asks alpha, beta and gamma in that order. */
    @Bean
    CompositeFlightProvider compositeFlightProvider(
            HttpFlightProvider alphaFlightProvider, HttpFlightProvider betaFlightProvider,
            HttpFlightProvider gammaFlightProvider) {
        return new CompositeFlightProvider(List.of(alphaFlightProvider, betaFlightProvider, gammaFlightProvider));
    }

    /** The composite with the {@link RuleEngine} applied to what it returns. The domain decides the order of the rules. */
    @Bean
    RuleApplyingFlightProvider ruleApplyingFlightProvider(
            CompositeFlightProvider compositeFlightProvider, PricingProperties pricing) {
        RuleEngine ruleEngine = new RuleEngine(
                new ArrivalAfterDepartureRule(),
                new DifferentAirportsRule(),
                new ContinuousRouteRule(),
                new NoOverlappingSegmentsRule(),
                new MinimumLayoverRule(MIN_LAYOVER),
                new MaximumLayoverRule(MAX_LAYOVER),
                new DeduplicationRule(),
                new MarkupRule(
                        new Markup(pricing.markupPercent()),
                        new Markup(pricing.budgetMarkupPercent()),
                        new ClasspathCarrierDirectory("reference/carriers.csv")),
                new FuelSurchargeRule(
                        new ClasspathAirportDirectory("reference/airports.csv"),
                        new PropertiesBlockedCountries(pricing.fuelSurcharge().blockedCountries()),
                        pricing.fuelSurcharge().amount()));
        return new RuleApplyingFlightProvider(compositeFlightProvider, ruleEngine);
    }

    /**
     * The parsers read the response bytes as UTF-8 themselves, so no message converter is involved.
     * Connect and read timeouts are the search timeout plus {@link #HTTP_TIMEOUT_MARGIN}, so an
     * abandoned call still ends by itself.
     */
    static RestClient api(String baseUrl, Duration timeout) {
        Duration httpTimeout = timeout.plus(HTTP_TIMEOUT_MARGIN);
        JdkClientHttpRequestFactory requestFactory =
                new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(httpTimeout).build());
        requestFactory.setReadTimeout(httpTimeout);
        return RestClient.builder()
                .requestFactory(requestFactory)
                .baseUrl(baseUrl)
                .build();
    }

    static String validated(String setting, String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(setting + " must be set to an absolute http(s) URL but was missing");
        }
        if (!isHttpUrl(value)) {
            throw new IllegalStateException(
                    setting + " must be an absolute http(s) URL but was '" + value + "'");
        }
        return value;
    }

    private static boolean isHttpUrl(String value) {
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            return uri.isAbsolute()
                    && (scheme.equals("http") || scheme.equals("https"))
                    && uri.getHost() != null && !uri.getHost().isBlank();
        } catch (URISyntaxException e) {
            return false;
        }
    }
}
