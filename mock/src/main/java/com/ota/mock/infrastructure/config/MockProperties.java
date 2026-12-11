package com.ota.mock.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Raw provider settings bound from {@code MOCK_PROVIDER_ID}, {@code MOCK_FORMAT}, {@code MOCK_SEED},
 * {@code MOCK_START_DATE} and {@code MOCK_DAYS}.
 * Values are kept as text; {@link MockConfiguration} validates them so startup fails with a clear message.
 */
@ConfigurationProperties("mock")
public record MockProperties(String providerId, String format, String seed, String startDate, String days) {
}
