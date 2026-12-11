package com.ota.infrastructure.provider;

import com.ota.domain.FlightProvider;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

/**
 * Wires one {@link FlightProvider} per provider: a {@link RestClient} on the configured base URL,
 * a generated {@link ProviderHttpApi} proxy and the provider's payload parser.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ProvidersProperties.class)
public class ProvidersConfiguration {

    @Bean
    FlightProvider alphaFlightProvider(ProvidersProperties properties) {
        String url = validated("providers.alpha-base-url", properties.alphaBaseUrl());
        return new HttpFlightProvider(new AlphaJsonParser(), api(url));
    }

    @Bean
    FlightProvider betaFlightProvider(ProvidersProperties properties) {
        String url = validated("providers.beta-base-url", properties.betaBaseUrl());
        return new HttpFlightProvider(new BetaXmlParser(), api(url));
    }

    @Bean
    FlightProvider gammaFlightProvider(ProvidersProperties properties) {
        String url = validated("providers.gamma-base-url", properties.gammaBaseUrl());
        return new HttpFlightProvider(new GammaCsvParser(), api(url));
    }

    /**
     * The mocks (and real providers) may send content types without a charset, which Spring would
     * decode as ISO-8859-1. The payloads are UTF-8, so the String converter defaults to it.
     */
    static ProviderHttpApi api(String baseUrl) {
        RestClient client = RestClient.builder()
                .baseUrl(baseUrl)
                .configureMessageConverters(converters ->
                        converters.withStringConverter(new StringHttpMessageConverter(StandardCharsets.UTF_8)))
                .build();
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(client))
                .build()
                .createClient(ProviderHttpApi.class);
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
