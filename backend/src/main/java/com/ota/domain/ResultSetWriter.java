package com.ota.domain;

import java.time.Instant;
import java.util.List;

/** Port for the streaming write of one result set, started by {@link ResultStore#begin}. */
public interface ResultSetWriter {

    /** Opens the intake of one Provider; the adapter buffers its priced offers in chunks. */
    StoredOfferIntake open(ProviderId provider);

    /** Makes the set ready, keeping the cheapest offer per itinerary of the Providers that succeeded. */
    ReadySetRef complete(List<ProviderOutcome> outcomes, Instant createdAt, Instant expiresAt);

    /** Removes the building set and all its rows. */
    void abort();
}
