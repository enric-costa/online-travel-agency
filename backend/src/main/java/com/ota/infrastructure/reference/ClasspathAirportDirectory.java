package com.ota.infrastructure.reference;

import com.ota.domain.AirportDirectory;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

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
        try (InputStream stream = ClasspathAirportDirectory.class.getClassLoader().getResourceAsStream(resourcePath)) {
            if (stream == null) {
                throw new IllegalStateException("Airport file not found on the classpath: " + resourcePath);
            }
            return parse(resourcePath, new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8)));
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read airport file " + resourcePath + ": " + e.getMessage(), e);
        }
    }

    private static Map<String, String> parse(String file, BufferedReader reader) throws IOException {
        Map<String, String> result = new HashMap<>();
        boolean headerSeen = false;
        int lineNumber = 0;
        String line;
        while ((line = reader.readLine()) != null) {
            lineNumber++;
            if (line.isBlank()) {
                continue;
            }
            if (!headerSeen) {
                requireHeader(file, lineNumber, line);
                headerSeen = true;
                continue;
            }
            addRow(file, lineNumber, line, result);
        }
        if (!headerSeen) {
            throw new IllegalStateException(file + ": missing header '" + HEADER + "'");
        }
        return result;
    }

    private static void requireHeader(String file, int lineNumber, String line) {
        if (!HEADER.equals(line.strip().toLowerCase(Locale.ROOT).replace(" ", ""))) {
            throw new IllegalStateException(
                    file + ", line " + lineNumber + ": expected header '" + HEADER + "' but was '" + line + "'");
        }
    }

    private static void addRow(String file, int lineNumber, String line, Map<String, String> result) {
        String[] fields = line.split(",", -1);
        if (fields.length != 2) {
            throw new IllegalStateException(
                    file + ", line " + lineNumber + ": expected 2 fields but found " + fields.length + " in '" + line + "'");
        }
        String iata = normalise(fields[0]);
        String country = normalise(fields[1]);
        if (!IATA.matcher(iata).matches()) {
            throw new IllegalStateException(
                    file + ", line " + lineNumber + ": invalid IATA code '" + fields[0] + "'");
        }
        if (!ISO_COUNTRIES.contains(country)) {
            throw new IllegalStateException(
                    file + ", line " + lineNumber + ": invalid country code '" + fields[1] + "'");
        }
        if (result.putIfAbsent(iata, country) != null) {
            throw new IllegalStateException(
                    file + ", line " + lineNumber + ": duplicate IATA code '" + iata + "'");
        }
    }

    private static String normalise(String value) {
        return value.strip().toUpperCase(Locale.ROOT);
    }
}
