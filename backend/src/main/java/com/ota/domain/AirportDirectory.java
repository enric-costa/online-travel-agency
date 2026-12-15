package com.ota.domain;

import java.util.Optional;

/**
 * Port of the reference data that tells in which country an airport is. Implementations accept the
 * IATA code in any case and with surrounding whitespace.
 */
public interface AirportDirectory {

    /** The upper-case ISO 3166-1 alpha-2 code of the airport's country, or empty when the airport is unknown. */
    Optional<String> countryOf(String iataCode);
}
