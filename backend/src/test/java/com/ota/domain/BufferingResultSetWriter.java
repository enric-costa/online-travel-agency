package com.ota.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * Test writer for fake stores: it keeps the offers of the Providers that committed and, on
 * {@link #complete}, hands one {@link ResultSet} to the fake's own {@code save}.
 */
final class BufferingResultSetWriter implements ResultSetWriter {

    private final SearchKey key;
    private final Function<ResultSet, UUID> save;
    private final List<PricedItinerary> committed = Collections.synchronizedList(new ArrayList<>());
    private volatile boolean aborted;

    BufferingResultSetWriter(SearchKey key, Function<ResultSet, UUID> save) {
        this.key = key;
        this.save = save;
    }

    @Override
    public StoredOfferIntake open(ProviderId provider) {
        List<PricedItinerary> taken = new ArrayList<>();
        return new StoredOfferIntake() {
            @Override
            public void accept(PricedItinerary offer) {
                taken.add(offer);
            }

            @Override
            public void commit() {
                committed.addAll(taken);
            }

            @Override
            public void discard() {
                taken.clear();
            }
        };
    }

    @Override
    public ReadySetRef complete(List<ProviderOutcome> outcomes, Instant createdAt, Instant expiresAt) {
        List<PricedItinerary> offers;
        synchronized (committed) {
            offers = List.copyOf(committed);
        }
        UUID id = save.apply(new ResultSet(key, offers, outcomes, createdAt, expiresAt));
        return new ReadySetRef(id, outcomes, offers.size(), expiresAt);
    }

    @Override
    public void abort() {
        aborted = true;
    }

    boolean aborted() {
        return aborted;
    }
}
