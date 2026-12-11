package com.ota.mock.domain;

/** The inclusive range of flights generated per Catalogue Day, between {@code min} and {@code max}. */
public record DailyVolume(int min, int max) {

    public static final int MIN_COUNT = 1;
    public static final int MAX_COUNT = 1_000_000;

    public DailyVolume {
        if (min < MIN_COUNT) {
            throw new IllegalArgumentException("min must be at least " + MIN_COUNT + " but was " + min);
        }
        if (max < min) {
            throw new IllegalArgumentException(
                    "max must be greater than or equal to min (" + min + ") but was " + max);
        }
        if (max > MAX_COUNT) {
            throw new IllegalArgumentException("max must be at most " + MAX_COUNT + " but was " + max);
        }
    }
}
