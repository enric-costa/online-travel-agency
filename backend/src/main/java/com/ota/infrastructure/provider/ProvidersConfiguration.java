package com.ota.infrastructure.provider;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

import com.ota.domain.FlightProvider;
import com.ota.infrastructure.search.SearchProperties;

/**
 * Wires one {@link FlightProvider} per provider: a {@link RestClient} on the configured base URL,
 * a generated {@link ProviderHttpApi} proxy and the provider's payload parser.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ProvidersProperties.class, SearchProperties.class})
public class ProvidersConfiguration {

    /**
     * Extra time the HTTP client waits beyond the search timeout. The shared search deadline must
     * always fire first so a slow provider is reported TIMED_OUT, not as a communication error from
     * the HTTP read timeout racing it.
     */
    static final Duration HTTP_TIMEOUT_MARGIN = Duration.ofSeconds(2);

    @Bean
    FlightProvider alphaFlightProvider(ProvidersProperties properties, SearchProperties search) {
        String url = validated("providers.alpha-base-url", properties.alphaBaseUrl());
        return new HttpFlightProvider(new AlphaJsonParser(), api(url, search.providerTimeout()));
    }

    @Bean
    FlightProvider betaFlightProvider(ProvidersProperties properties, SearchProperties search) {
        String url = validated("providers.beta-base-url", properties.betaBaseUrl());
        return new HttpFlightProvider(new BetaXmlParser(), api(url, search.providerTimeout()));
    }

    @Bean
    FlightProvider gammaFlightProvider(ProvidersProperties properties, SearchProperties search) {
        String url = validated("providers.gamma-base-url", properties.gammaBaseUrl());
        return new HttpFlightProvider(new GammaCsvParser(), api(url, search.providerTimeout()));
    }

    /**
     * The mocks (and real providers) may send content types without a charset, which Spring would
     * decode as ISO-8859-1. The payloads are UTF-8, so the String converter defaults to it.
     * Connect and read timeouts are the search timeout plus {@link #HTTP_TIMEOUT_MARGIN}, so an
     * abandoned call still ends by itself.
     */
    static ProviderHttpApi api(String baseUrl, Duration timeout) {
        Duration httpTimeout = timeout.plus(HTTP_TIMEOUT_MARGIN);
        JdkClientHttpRequestFactory requestFactory =
                new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(httpTimeout).build());
        requestFactory.setReadTimeout(httpTimeout);
        RestClient client = RestClient.builder()
                .requestFactory(requestFactory)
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
