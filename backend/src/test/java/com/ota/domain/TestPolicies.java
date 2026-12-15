package com.ota.domain;

import java.math.BigDecimal;
import java.util.Optional;

/** Fuel surcharge policies for tests that are not about the surcharge. */
public final class TestPolicies {

    private TestPolicies() { }

    /** A policy with an empty blocklist, so every itinerary is priced as markup only. */
    public static FuelSurchargePolicy noSurcharge() {
        return new FuelSurchargePolicy(code -> Optional.of("XX"), country -> false, new BigDecimal("45.00"));
    }
}
