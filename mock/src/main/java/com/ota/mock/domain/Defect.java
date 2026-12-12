package com.ota.mock.domain;

/** The kind of invalidity built into an itinerary. {@code NONE} marks a valid one. */
public enum Defect {
    NONE,
    SECOND_LEG_BEFORE_FIRST_ARRIVAL,
    SHORT_LAYOVER,
    AIRPORT_MISMATCH,
    LONG_LAYOVER,
    ARRIVAL_BEFORE_DEPARTURE,
    SAME_ORIGIN_AND_DESTINATION
}
