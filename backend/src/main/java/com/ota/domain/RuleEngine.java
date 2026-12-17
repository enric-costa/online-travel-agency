package com.ota.domain;

import java.util.List;

/**
 * Runs all the business rules over the offers of a search, in the one order that is correct:
 * <ol>
 *   <li>the rules that drop impossible itineraries, so no later rule works on them;</li>
 *   <li>deduplication, on the providers' base prices, so the markup never changes which offer is cheapest;</li>
 *   <li>the markup;</li>
 *   <li>the fuel surcharge, last, so it is not marked up.</li>
 * </ol>
 * Every rule is passed in, typed, so the caller chooses how each one is built but cannot change the order
 * or swap two rules by mistake.
 */
public final class RuleEngine implements BusinessRule {

    private final BusinessRule rules;

    public RuleEngine(ArrivalAfterDepartureRule arrivalAfterDeparture,
                      DifferentAirportsRule differentAirports,
                      ContinuousRouteRule continuousRoute,
                      NoOverlappingSegmentsRule noOverlappingSegments,
                      MinimumLayoverRule minimumLayover,
                      MaximumLayoverRule maximumLayover,
                      DeduplicationRule deduplication,
                      MarkupRule markup,
                      FuelSurchargeRule fuelSurcharge) {
        this.rules = arrivalAfterDeparture
                .andThen(differentAirports)
                .andThen(continuousRoute)
                .andThen(noOverlappingSegments)
                .andThen(minimumLayover)
                .andThen(maximumLayover)
                .andThen(deduplication)
                .andThen(markup)
                .andThen(fuelSurcharge);
    }

    @Override
    public List<ProviderOffer> apply(List<ProviderOffer> offers) {
        return rules.apply(offers);
    }
}
