package com.ota.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Reference to a ready stored set: enough to read its pages and report its provider statuses. */
public record ReadySetRef(UUID id, List<ProviderOutcome> outcomes, int offerCount, Instant expiresAt) {

    public ReadySetRef {
        if (id == null || expiresAt == null) {
            throw new IllegalArgumentException("id and expiresAt must not be null");
        }
        if (outcomes == null || outcomes.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("outcomes must not be null or contain null");
        }
        if (offerCount < 0) {
            throw new IllegalArgumentException("offerCount must not be negative but was " + offerCount);
        }
        outcomes = List.copyOf(outcomes);
    }
}
