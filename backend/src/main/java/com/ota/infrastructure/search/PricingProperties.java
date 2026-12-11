package com.ota.infrastructure.search;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Pricing settings ({@code pricing.markup-percent}). Range validation happens in
 * {@link SearchConfiguration} so that failures name the setting and the value.
 */
@ConfigurationProperties("pricing")
public record PricingProperties(@DefaultValue("5") BigDecimal markupPercent) {
}
