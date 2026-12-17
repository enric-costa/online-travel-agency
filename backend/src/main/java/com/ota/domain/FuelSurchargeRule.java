package com.ota.domain;

import java.math.BigDecimal;
import java.util.List;

/**
 * Adds a flat fuel surcharge, once per itinerary, when the country of the first segment's origin airport is
 * blocked. Connections and destinations never trigger it. An airport missing from the directory is not
 * surcharged. The surcharge is added after the markup, so it is not marked up.
 */
public final class FuelSurchargeRule implements BusinessRule {

    private final AirportDirectory airports;
    private final BlockedCountries blockedCountries;
    private final BigDecimal amount;

    public FuelSurchargeRule(AirportDirectory airports, BlockedCountries blockedCountries, BigDecimal amount) {
        if (airports == null || blockedCountries == null || amount == null) {
            throw new IllegalArgumentException("airports, blockedCountries and amount must not be null");
        }
        if (amount.signum() < 0 || amount.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("amount must be non-negative with at most 2 decimals but was " + amount);
        }
        this.airports = airports;
        this.blockedCountries = blockedCountries;
        this.amount = amount.setScale(2);
    }

    @Override
    public List<ProviderOffer> apply(List<ProviderOffer> offers) {
        return offers.stream().map(this::surcharged).toList();
    }

    private ProviderOffer surcharged(ProviderOffer offer) {
        if (!departsFromBlockedCountry(offer)) {
            return offer;
        }
        Money surcharge = new Money(amount, offer.price().currency());
        return new ProviderOffer(offer.provider(), offer.offerId(), offer.segments(), offer.price().plus(surcharge));
    }

    private boolean departsFromBlockedCountry(ProviderOffer offer) {
        return airports.countryOf(offer.segments().getFirst().origin())
                .map(blockedCountries::contains)
                .orElse(false);
    }
}
