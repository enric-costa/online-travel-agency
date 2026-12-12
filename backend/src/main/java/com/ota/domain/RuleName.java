package com.ota.domain;

/**
 * Stable names of the itinerary validation rules. The declaration order is the order in which
 * violations are reported.
 */
public enum RuleName {
    ARRIVAL_NOT_AFTER_DEPARTURE,
    SAME_ORIGIN_AND_DESTINATION,
    BROKEN_ROUTE,
    OVERLAPPING_SEGMENTS,
    LAYOVER_TOO_SHORT,
    LAYOVER_TOO_LONG
}
