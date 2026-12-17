package com.ota.domain;

import java.util.Optional;

/** Which page of a result to read: the first one, or the one a {@link PageAnchor} points to. */
public record PageRequest(Optional<PageAnchor> anchor, int size) {

    public PageRequest {
        if (anchor == null) {
            throw new IllegalArgumentException("anchor must not be null");
        }
        if (size < 1) {
            throw new IllegalArgumentException("size must be positive but was " + size);
        }
    }

    public static PageRequest first(int size) {
        return new PageRequest(Optional.empty(), size);
    }

    public static PageRequest at(PageAnchor anchor, int size) {
        return new PageRequest(Optional.of(anchor), size);
    }
}
