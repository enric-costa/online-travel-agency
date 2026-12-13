package com.ota.domain;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** What a single flight produced. It is shared by the Leader and the Followers, each builds its own page. */
sealed interface FlightOutcome {

    /** A ready set found by the Leader's re-check of the store. */
    record Stored(ReadySetRef ref) implements FlightOutcome {
        public Stored {
            Objects.requireNonNull(ref, "ref");
        }
    }

    /** A live aggregation and the id of its saved set, empty when it was not saved. */
    record Live(AggregatedResult result, Optional<UUID> savedId) implements FlightOutcome {
        public Live {
            Objects.requireNonNull(result, "result");
            Objects.requireNonNull(savedId, "savedId");
        }
    }
}
