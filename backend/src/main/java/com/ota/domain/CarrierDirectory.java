package com.ota.domain;

import java.util.Optional;

/**
 * Port of the reference data that tells which kind of airline a carrier is. Implementations accept
 * the carrier code in any case and with surrounding whitespace.
 */
public interface CarrierDirectory {

    /** The type of the carrier with this code, or empty when the carrier is unknown. */
    Optional<CarrierType> typeOf(String carrierCode);
}
