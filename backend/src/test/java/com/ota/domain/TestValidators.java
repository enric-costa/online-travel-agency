package com.ota.domain;

import java.util.List;

/**
 * Validators for tests whose offers are random or only describe pricing, selection or provider
 * behaviour. Tests of validation itself use {@link ItineraryValidator#standard(LayoverPolicy)}.
 */
public final class TestValidators {

    private TestValidators() { }

    /** A validator that accepts every offer, so the test is unaffected by the validation rules. */
    public static ItineraryValidator acceptAll() {
        return new ItineraryValidator(List.of(new ValidationRule() {
            @Override
            public RuleName name() {
                return RuleName.ARRIVAL_NOT_AFTER_DEPARTURE;
            }

            @Override
            public boolean isViolatedBy(ProviderOffer offer) {
                return false;
            }
        }));
    }
}
