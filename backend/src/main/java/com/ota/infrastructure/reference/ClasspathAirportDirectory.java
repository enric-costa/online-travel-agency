package com.ota.infrastructure.reference;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import com.ota.domain.AirportDirectory;

/**
 * Airport countries read once from a classpath CSV (header {@code iata,country}).
 *
 * <p>The file is validated at construction: every row needs exactly two fields, a three-letter IATA code, an ISO
 * 3166-1 alpha-2 country and a code that appears only once. A bad file fails fast with the file, line and value.
 */
public final class ClasspathAirportDirectory implements AirportDirectory {

    private static final String HEADER = "iata,country";
    private static final Pattern IATA = Pattern.compile("[A-Z]{3}");
    private static final Set<String> ISO_COUNTRIES = Set.of(Locale.getISOCountries());

    private final Map<String, String> countryByIata;

    public ClasspathAirportDirectory(String resourcePath) {
        this.countryByIata = Map.copyOf(load(resourcePath));
    }

    @Override
    public Optional<String> countryOf(String iataCode) {
        return iataCode == null ? Optional.empty() : Optional.ofNullable(countryByIata.get(normalise(iataCode)));
    }

    private static Map<String, String> load(String resourcePath) {
        Map<String, String> result = new HashMap<>();
        ReferenceCsv.read("Airport", resourcePath, HEADER).forEach(row -> addRow(row, result));
        return result;
    }

    private static void addRow(ReferenceCsv.Row row, Map<String, String> result) {
        row.requireFieldCount(2);
        String iata = normalise(row.fields()[0]);
        String country = normalise(row.fields()[1]);
        if (!IATA.matcher(iata).matches()) {
            throw row.fail("invalid IATA code '" + row.fields()[0] + "'");
        }
        if (!ISO_COUNTRIES.contains(country)) {
            throw row.fail("invalid country code '" + row.fields()[1] + "'");
        }
        if (result.putIfAbsent(iata, country) != null) {
            throw row.fail("duplicate IATA code '" + iata + "'");
        }
    }

    private static String normalise(String value) {
        return value.strip().toUpperCase(Locale.ROOT);
    }
}
