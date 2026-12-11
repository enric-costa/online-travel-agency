package com.ota.infrastructure.provider;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Base URLs of the three flight providers ({@code providers.alpha-base-url} and so on).
 * Validation happens in {@link ProvidersConfiguration} so that failures name the setting.
 */
@ConfigurationProperties("providers")
public record ProvidersProperties(String alphaBaseUrl, String betaBaseUrl, String gammaBaseUrl) {
}
