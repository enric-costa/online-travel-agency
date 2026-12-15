package com.ota.domain;

import java.math.BigDecimal;
import java.util.Optional;

/** Fuel surcharge policies for tests that are not about the surcharge. */
public final class TestPolicies {

    private TestPolicies() { }

    /** A markup policy that applies the same markup to every itinerary, as if every carrier were full service. */
    public static MarkupPolicy markup(Markup markup) {
        return new MarkupPolicy(markup, markup, code -> Optional.of(CarrierType.FULL_SERVICE));
    }

    /** A policy with an empty blocklist, so every itinerary is priced as markup only. */
    public static FuelSurchargePolicy noSurcharge() {
        return new FuelSurchargePolicy(code -> Optional.of("XX"), country -> false, new BigDecimal("45.00"));
    }
}
