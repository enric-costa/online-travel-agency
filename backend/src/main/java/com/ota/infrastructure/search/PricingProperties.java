package com.ota.infrastructure.search;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Pricing settings ({@code pricing.markup-percent}, {@code pricing.budget-markup-percent}, {@code pricing.fuel-surcharge.*}). Validation
 * happens in {@link SearchConfiguration} so that failures name the setting and the value.
 */
@ConfigurationProperties("pricing")
public record PricingProperties(
        @DefaultValue("5") BigDecimal markupPercent,
        @DefaultValue("12") BigDecimal budgetMarkupPercent,
        @DefaultValue FuelSurcharge fuelSurcharge) {

    /** Countries whose departures carry the surcharge (empty by default) and the flat amount charged. */
    public record FuelSurcharge(List<String> blockedCountries, @DefaultValue("45.00") BigDecimal amount) {
    }
}
