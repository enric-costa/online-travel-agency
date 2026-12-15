package com.ota.domain;

import java.math.BigDecimal;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Flat fuel surcharge charged once per itinerary when the country of the first segment's origin airport
 * is blocked. Connections and destinations never trigger it. An airport missing from the directory is not
 * surcharged and is reported once per code.
 */
public final class FuelSurchargePolicy {

    private static final System.Logger LOG = System.getLogger(FuelSurchargePolicy.class.getName());

    private final AirportDirectory airports;
    private final BlockedCountries blockedCountries;
    private final BigDecimal amount;
    private final Set<String> reportedUnknownCodes = ConcurrentHashMap.newKeySet();

    public FuelSurchargePolicy(AirportDirectory airports, BlockedCountries blockedCountries, BigDecimal amount) {
        if (airports == null) {
            throw new IllegalArgumentException("Airport directory must not be null");
        }
        if (blockedCountries == null) {
            throw new IllegalArgumentException("Blocked countries must not be null");
        }
        if (amount == null) {
            throw new IllegalArgumentException("Fuel surcharge amount must not be null");
        }
        if (amount.signum() < 0) {
            throw new IllegalArgumentException("Fuel surcharge amount must not be negative but was " + amount);
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException(
                    "Fuel surcharge amount must have at most 2 decimals but was " + amount);
        }
        this.airports = airports;
        this.blockedCountries = blockedCountries;
        this.amount = amount.setScale(2);
    }

    /** The surcharge of the offer's itinerary, in the currency of the offer price; 0.00 when none applies. */
    public Money surchargeFor(ProviderOffer offer) {
        String origin = offer.segments().getFirst().origin();
        boolean blocked = airports.countryOf(origin)
                .map(blockedCountries::contains)
                .orElseGet(() -> {
                    warnOnce(origin);
                    return false;
                });
        return new Money(blocked ? amount : BigDecimal.ZERO, offer.price().currency());
    }

    private void warnOnce(String code) {
        if (reportedUnknownCodes.add(code)) {
            LOG.log(System.Logger.Level.WARNING,
                    "Airport %s is not in the airport directory, no fuel surcharge applied".formatted(code));
        }
    }
}
