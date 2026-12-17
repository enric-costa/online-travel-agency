package com.ota.domain;

import java.util.List;

/**
 * One business rule over the offers of a search: it drops the offers that do not apply, collapses
 * duplicates or changes prices. It never changes the list it receives.
 */
@FunctionalInterface
public interface BusinessRule {

    List<ProviderOffer> apply(List<ProviderOffer> offers);

    /** A rule that applies this one first and then {@code next} to its result. */
    default BusinessRule andThen(BusinessRule next) {
        return offers -> next.apply(apply(offers));
    }
}
