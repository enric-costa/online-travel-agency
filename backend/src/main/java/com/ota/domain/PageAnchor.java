package com.ota.domain;

/**
 * What a cursor stands for: a position in the order of a result and the direction to read from it.
 * {@link Direction#FORWARD} means the offers after the position, {@link Direction#BACKWARD} the offers before it.
 */
public record PageAnchor(Direction direction, SortPosition position) {

    public PageAnchor {
        if (direction == null || position == null) {
            throw new IllegalArgumentException("direction and position must not be null");
        }
    }
}
