package com.ota.domain;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Chooses the markup of an itinerary: the budget markup when any segment is flown by a budget carrier,
 * the standard markup otherwise. The budget markup replaces the standard one. A carrier missing from the
 * directory is not budget and is reported once per code.
 */
public final class MarkupPolicy {

    private static final System.Logger LOG = System.getLogger(MarkupPolicy.class.getName());

    private final Markup standard;
    private final Markup budget;
    private final CarrierDirectory carriers;
    private final Set<String> reportedUnknownCodes = ConcurrentHashMap.newKeySet();

    public MarkupPolicy(Markup standard, Markup budget, CarrierDirectory carriers) {
        if (standard == null) {
            throw new IllegalArgumentException("Standard markup must not be null");
        }
        if (budget == null) {
            throw new IllegalArgumentException("Budget markup must not be null");
        }
        if (carriers == null) {
            throw new IllegalArgumentException("Carrier directory must not be null");
        }
        this.standard = standard;
        this.budget = budget;
        this.carriers = carriers;
    }

    /** The markup to apply to the offer's itinerary. */
    public Markup markupFor(ProviderOffer offer) {
        boolean anyBudget = offer.segments().stream()
                .map(FlightSegment::carrierCode)
                .anyMatch(this::isBudget);
        return anyBudget ? budget : standard;
    }

    private boolean isBudget(String carrierCode) {
        return carriers.typeOf(carrierCode)
                .map(type -> type == CarrierType.BUDGET)
                .orElseGet(() -> {
                    warnOnce(carrierCode);
                    return false;
                });
    }

    private void warnOnce(String code) {
        if (reportedUnknownCodes.add(code)) {
            LOG.log(System.Logger.Level.WARNING,
                    "Carrier %s is not in the carrier directory, standard markup applied".formatted(code));
        }
    }
}
