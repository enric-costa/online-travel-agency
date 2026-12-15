package com.ota.domain;

/**
 * Port of the set of countries whose departures carry the fuel surcharge. Revenue management decides
 * its content; the domain only asks whether a country is in it.
 */
public interface BlockedCountries {

    /** Whether flights departing from this ISO 3166-1 alpha-2 country code are surcharged. */
    boolean contains(String countryCode);
}
