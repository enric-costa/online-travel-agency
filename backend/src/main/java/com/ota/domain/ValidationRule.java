package com.ota.domain;

/**
 * One named business rule that decides whether a provider offer is an impossible itinerary.
 */
public interface ValidationRule {

    RuleName name();

    /** Returns true when the offer breaks this rule. Never changes the offer. */
    boolean isViolatedBy(ProviderOffer offer);
}
