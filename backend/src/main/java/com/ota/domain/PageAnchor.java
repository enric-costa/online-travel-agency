package com.ota.domain;

import java.util.UUID;

/** What a cursor stands for: a stored set, the search it belongs to, a direction and a position. */
public record PageAnchor(UUID resultSetId, SearchKey key, Direction direction, SortPosition position) {

    public PageAnchor {
        if (resultSetId == null || key == null || direction == null || position == null) {
            throw new IllegalArgumentException("resultSetId, key, direction and position must not be null");
        }
    }
}
