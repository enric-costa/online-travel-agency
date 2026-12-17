package com.ota.domain;

import java.util.List;

/**
 * Adds the OTA markup to the price of each offer: the budget markup when any segment is flown by a budget
 * carrier, the standard markup otherwise. The budget markup replaces the standard one. A carrier missing
 * from the directory is not budget.
 */
public final class MarkupRule implements BusinessRule {

    private final Markup standard;
    private final Markup budget;
    private final CarrierDirectory carriers;

    public MarkupRule(Markup standard, Markup budget, CarrierDirectory carriers) {
        if (standard == null || budget == null || carriers == null) {
            throw new IllegalArgumentException("standard, budget and carriers must not be null");
        }
        this.standard = standard;
        this.budget = budget;
        this.carriers = carriers;
    }

    @Override
    public List<ProviderOffer> apply(List<ProviderOffer> offers) {
        return offers.stream().map(this::marked).toList();
    }

    private ProviderOffer marked(ProviderOffer offer) {
        Markup markup = isBudget(offer) ? budget : standard;
        return new ProviderOffer(offer.provider(), offer.offerId(), offer.segments(), markup.applyTo(offer.price()));
    }

    private boolean isBudget(ProviderOffer offer) {
        return offer.segments().stream()
                .map(FlightSegment::carrierCode)
                .anyMatch(code -> carriers.typeOf(code).filter(type -> type == CarrierType.BUDGET).isPresent());
    }
}
