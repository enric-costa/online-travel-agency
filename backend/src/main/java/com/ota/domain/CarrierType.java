package com.ota.domain;

/**
 * The commercial kind of an airline. It decides which markup applies to the itineraries the airline
 * flies.
 */
public enum CarrierType {
    /** A low-cost airline. */
    BUDGET,
    /** A traditional airline that is not low-cost. */
    FULL_SERVICE
}
