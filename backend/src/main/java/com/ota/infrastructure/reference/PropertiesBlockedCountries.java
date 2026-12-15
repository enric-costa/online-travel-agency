package com.ota.infrastructure.reference;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.ota.domain.BlockedCountries;

/**
 * Blocklist backed by configuration. Codes are trimmed, upper-cased and deduplicated, and each must be an
 * ISO 3166-1 alpha-2 country; an invalid code fails fast naming the value.
 */
public final class PropertiesBlockedCountries implements BlockedCountries {

    private static final Set<String> ISO_COUNTRIES = Set.of(Locale.getISOCountries());

    private final Set<String> codes;

    public PropertiesBlockedCountries(Collection<String> configured) {
        List<String> source = configured == null ? List.of() : List.copyOf(configured.stream()
                .map(code -> code == null ? "" : code)
                .toList());
        this.codes = source.stream()
                .map(PropertiesBlockedCountries::normalise)
                .flatMap(PropertiesBlockedCountries::validated)
                .collect(Collectors.toUnmodifiableSet());
    }

    private static String normalise(String code) {
        return code.strip().toUpperCase(Locale.ROOT);
    }

    private static Stream<String> validated(String code) {
        if (!ISO_COUNTRIES.contains(code)) {
            throw new IllegalArgumentException("Not an ISO 3166-1 alpha-2 country code: '" + code + "'");
        }
        return Stream.of(code);
    }

    @Override
    public boolean contains(String countryCode) {
        return countryCode != null && codes.contains(normalise(countryCode));
    }
}
