package com.ota.domain;

import java.util.List;
import java.util.Objects;

/**
 * Runs a set of named validation rules over a provider offer and reports which ones it breaks.
 * It never changes the offer.
 */
public final class ItineraryValidator {

    private final List<ValidationRule> rules;

    /**
     * @throws IllegalArgumentException when the list is null or empty, has a null element, or holds
     *                                  two rules with the same {@link RuleName}
     */
    public ItineraryValidator(List<ValidationRule> rules) {
        if (rules == null || rules.isEmpty()) {
            throw new IllegalArgumentException("rules must not be null or empty");
        }
        if (rules.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("rules must not contain null");
        }
        if (rules.stream().map(ValidationRule::name).distinct().count() != rules.size()) {
            throw new IllegalArgumentException("rules must not repeat a rule name");
        }
        this.rules = List.copyOf(rules);
    }

    /** A validator with the six standard rules and the layover thresholds of the policy. */
    public static ItineraryValidator standard(LayoverPolicy policy) {
        if (policy == null) {
            throw new IllegalArgumentException("policy must not be null");
        }
        return new ItineraryValidator(ValidationRules.standard(policy));
    }

    /** The names of the rules the offer breaks, each once, in {@link RuleName} order. */
    public List<RuleName> violations(ProviderOffer offer) {
        if (offer == null) {
            throw new IllegalArgumentException("offer must not be null");
        }
        return rules.stream()
                .filter(rule -> rule.isViolatedBy(offer))
                .map(ValidationRule::name)
                .sorted()
                .toList();
    }

    public boolean isValid(ProviderOffer offer) {
        return violations(offer).isEmpty();
    }
}
