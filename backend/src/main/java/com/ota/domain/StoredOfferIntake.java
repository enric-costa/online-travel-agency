package com.ota.domain;

/** Same operations as {@link OfferIntake} on offers that are already priced, for the streaming write of a set. */
public interface StoredOfferIntake {

    void accept(PricedItinerary offer);

    void commit();

    void discard();
}
