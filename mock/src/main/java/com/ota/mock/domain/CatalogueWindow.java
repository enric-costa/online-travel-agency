package com.ota.mock.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.stream.IntStream;

/** The consecutive Catalogue Days a catalogue covers, from {@code startDate}, 1 to 31 days long. */
public record CatalogueWindow(LocalDate startDate, int days) {
    public static final int MIN_DAYS = 1;
    public static final int MAX_DAYS = 31;

    public CatalogueWindow {
        Objects.requireNonNull(startDate, "startDate");
        if (days < MIN_DAYS || days > MAX_DAYS) {
            throw new IllegalArgumentException(
                    "days must be between " + MIN_DAYS + " and " + MAX_DAYS + " but was " + days);
        }
    }

    /** Whether {@code date} is one of the Catalogue Days. */
    public boolean contains(LocalDate date) {
        return date != null && !date.isBefore(startDate) && date.isBefore(startDate.plusDays(days));
    }

    /** The Catalogue Days in date order, {@code startDate} to {@code startDate + days - 1}. */
    public List<LocalDate> dates() {
        return IntStream.range(0, days).mapToObj(startDate::plusDays).toList();
    }
}
