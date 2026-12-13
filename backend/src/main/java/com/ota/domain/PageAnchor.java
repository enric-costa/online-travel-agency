package com.ota.domain;

import java.util.UUID;

/** What a cursor stands for: a stored set, the search it belongs to, a direction, a position and the filter of the page. */
public record PageAnchor(UUID resultSetId, SearchKey key, Direction direction, SortPosition position,
        OfferFilter filter) {

    public PageAnchor {
        if (resultSetId == null || key == null || direction == null || position == null || filter == null) {
            throw new IllegalArgumentException("resultSetId, key, direction, position and filter must not be null");
        }
    }
}
