package com.ota.domain;

import java.time.Duration;
import java.time.Instant;

/** How long a stored result set stays valid: one duration for complete sets, a shorter one for partial sets. */
public record ResultTtl(Duration complete, Duration partial) {

    public ResultTtl {
        complete = positive("complete", complete);
        partial = positive("partial", partial);
    }

    /** The instant a set created at {@code createdAt} stops being valid. */
    public Instant expiresAt(Instant createdAt, boolean partialSet) {
        if (createdAt == null) {
            throw new IllegalArgumentException("createdAt must not be null");
        }
        return createdAt.plus(partialSet ? partial : complete);
    }

    private static Duration positive(String field, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(field + " ttl must be a positive duration but was " + value);
        }
        return value;
    }
}
