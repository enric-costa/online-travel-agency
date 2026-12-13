package com.ota.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Keeps the offers of one Provider in memory. All intakes of one search share a counter, so the sum of
 * the offers held by every Provider stays within {@code limit}. The Provider that crosses it fails with
 * {@link InMemoryLimitExceededException}; discarding an intake gives its offers back to the counter.
 */
public final class InMemoryOfferIntake implements OfferIntake {

    private final AtomicLong shared;
    private final long limit;
    private final List<ProviderOffer> offers = new ArrayList<>();

    public InMemoryOfferIntake(AtomicLong shared, long limit) {
        if (shared == null) {
            throw new IllegalArgumentException("shared counter must not be null");
        }
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive but was " + limit);
        }
        this.shared = shared;
        this.limit = limit;
    }

    @Override
    public void accept(ProviderOffer offer) {
        if (shared.incrementAndGet() > limit) {
            shared.decrementAndGet();
            throw new InMemoryLimitExceededException(limit);
        }
        offers.add(offer);
    }

    @Override
    public void commit() {
        // Nothing to flush: the offers stay here until the engine reads them.
    }

    @Override
    public void discard() {
        shared.addAndGet(-offers.size());
        offers.clear();
    }

    /** The offers taken so far, in arrival order. */
    public List<ProviderOffer> offers() {
        return List.copyOf(offers);
    }
}
