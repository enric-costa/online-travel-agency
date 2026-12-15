package com.ota.infrastructure.reference;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class ClasspathAirportDirectoryPropertyTest {

    private static final int CASES = 150;
    private static final String RESOURCE_DIR = "reference-property-test";
    private static final String[] COUNTRIES = Locale.getISOCountries();
    private static final String[] BAD_IATA = {"AB", "ABCD", "A1B", "12C", "A-B", " "};
    private static final String[] BAD_COUNTRY = {"ZZ", "XX", "E", "ESP", "1A", " "};

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 1.2, 1.5, 1.6</b>
     */
    @DisplayName("Feature: 017_dynamic_fuel_surcharge_blocklist, Property 6: The reference file is accepted or "
            + "rejected as a whole")
    @ParameterizedTest(name = "Feature: 017_dynamic_fuel_surcharge_blocklist, Property 6: The reference file is "
            + "accepted or rejected as a whole [seed={0}]")
    @MethodSource("seeds")
    void fileIsAcceptedOrRejectedAsAWhole(long seed) throws Exception {
        Random random = new Random(seed);
        GeneratedFile generated = generate(random);
        String resource = RESOURCE_DIR + "/airports-" + seed + ".csv";
        Path file = classpathRoot().resolve(resource);
        Files.createDirectories(file.getParent());
        Files.writeString(file, generated.content(), StandardCharsets.UTF_8);
        try {
            if (generated.firstBadLine() == 0) {
                ClasspathAirportDirectory directory = new ClasspathAirportDirectory(resource);
                generated.rows().forEach((iata, country) -> {
                    assertThat(directory.countryOf(iata)).contains(country);
                    assertThat(directory.countryOf(" " + iata.toLowerCase(Locale.ROOT) + " ")).contains(country);
                });
                assertThat(directory.countryOf(absentCode(generated.rows()))).isEmpty();
            } else {
                assertThatThrownBy(() -> new ClasspathAirportDirectory(resource))
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining(resource)
                        .hasMessageContaining(", line " + generated.firstBadLine() + ":");
            }
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private record GeneratedFile(String content, Map<String, String> rows, int firstBadLine) {
    }

    private static GeneratedFile generate(Random random) {
        List<String> lines = new ArrayList<>();
        Map<String, String> validRows = new LinkedHashMap<>();
        int firstBadLine = 0;

        if (random.nextInt(4) == 0) {
            lines.add("");
        }
        lines.add(random.nextBoolean() ? "iata,country" : " IATA , Country ");

        int rowCount = random.nextInt(13);
        int badRowIndex = random.nextBoolean() && rowCount > 0 ? random.nextInt(rowCount) : -1;
        for (int i = 0; i < rowCount; i++) {
            if (random.nextInt(5) == 0) {
                lines.add(random.nextBoolean() ? "" : "   ");
            }
            String row;
            if (i == badRowIndex) {
                row = invalidRow(random, validRows);
                if (firstBadLine == 0) {
                    firstBadLine = lines.size() + 1;
                }
            } else {
                String iata = freshCode(random, validRows);
                String country = COUNTRIES[random.nextInt(COUNTRIES.length)];
                if (firstBadLine == 0) {
                    validRows.put(iata, country);
                }
                row = decorate(random, iata, country);
            }
            lines.add(row);
        }
        return new GeneratedFile(String.join("\n", lines) + (random.nextBoolean() ? "\n" : ""), validRows, firstBadLine);
    }

    /** An offending row; a duplicate is only possible once a valid row exists. */
    private static String invalidRow(Random random, Map<String, String> validRows) {
        int kinds = validRows.isEmpty() ? 4 : 5;
        return switch (random.nextInt(kinds)) {
            case 0 -> random.nextBoolean() ? "MAD" : "MAD,ES,X";
            case 1 -> BAD_IATA[random.nextInt(BAD_IATA.length)] + "," + COUNTRIES[random.nextInt(COUNTRIES.length)];
            case 2 -> freshCode(random, validRows) + "," + BAD_COUNTRY[random.nextInt(BAD_COUNTRY.length)];
            case 3 -> ",";
            default -> {
                String taken = new ArrayList<>(validRows.keySet()).get(random.nextInt(validRows.size()));
                yield decorate(random, taken, COUNTRIES[random.nextInt(COUNTRIES.length)]);
            }
        };
    }

    private static String decorate(Random random, String iata, String country) {
        String code = random.nextBoolean() ? iata : iata.toLowerCase(Locale.ROOT);
        String cc = random.nextBoolean() ? country : country.toLowerCase(Locale.ROOT);
        return (random.nextBoolean() ? " " : "") + code + (random.nextBoolean() ? " " : "") + "," + cc
                + (random.nextBoolean() ? " " : "");
    }

    private static String freshCode(Random random, Map<String, String> taken) {
        String code;
        do {
            code = "" + letter(random) + letter(random) + letter(random);
        } while (taken.containsKey(code));
        return code;
    }

    private static String absentCode(Map<String, String> rows) {
        return freshCode(new Random(rows.hashCode()), rows);
    }

    private static char letter(Random random) {
        return (char) ('A' + random.nextInt(26));
    }

    private static Path classpathRoot() throws URISyntaxException, IOException {
        return Path.of(ClasspathAirportDirectoryPropertyTest.class.getProtectionDomain().getCodeSource()
                .getLocation().toURI());
    }
}
