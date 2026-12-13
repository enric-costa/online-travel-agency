package com.ota.domain;

/** Receives the offers of one Provider on one miss. Used by one thread. */
public interface OfferIntake {

    /** Takes one offer that already passed validation. */
    void accept(ProviderOffer offer);

    /** The Provider finished: flush and keep what was taken. */
    void commit();

    /** The Provider failed, timed out or was cancelled: drop what was taken. */
    void discard();
}
