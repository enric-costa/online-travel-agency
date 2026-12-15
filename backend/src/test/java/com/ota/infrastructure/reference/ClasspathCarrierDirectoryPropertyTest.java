package com.ota.infrastructure.reference;

import com.ota.domain.CarrierType;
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

class ClasspathCarrierDirectoryPropertyTest {

    private static final int CASES = 150;
    private static final String RESOURCE_DIR = "reference-property-test";
    private static final String ALPHANUMERIC = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final String[] BAD_CODE = {"A", "ABCD", "A-B", "A B", "", " ", "ÑÑ"};
    private static final String[] BAD_TYPE = {"LOW_COST", "", " ", "BUDGETS", "FULL SERVICE", "full-service"};

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 1.2, 1.5, 1.6</b>
     */
    @DisplayName("Feature: 018_budget_carrier_markup, Property 6: The carrier file is accepted or rejected as a whole")
    @ParameterizedTest(name = "Feature: 018_budget_carrier_markup, Property 6: The carrier file is accepted or "
            + "rejected as a whole [seed={0}]")
    @MethodSource("seeds")
    void fileIsAcceptedOrRejectedAsAWhole(long seed) throws Exception {
        Random random = new Random(seed);
        GeneratedFile generated = generate(random);
        String resource = RESOURCE_DIR + "/carriers-" + seed + ".csv";
        Path file = classpathRoot().resolve(resource);
        Files.createDirectories(file.getParent());
        Files.writeString(file, generated.content(), StandardCharsets.UTF_8);
        try {
            if (generated.firstBadLine() == 0) {
                ClasspathCarrierDirectory directory = new ClasspathCarrierDirectory(resource);
                generated.rows().forEach((code, type) -> {
                    assertThat(directory.typeOf(code)).contains(type);
                    assertThat(directory.typeOf(" " + code.toLowerCase(Locale.ROOT) + " ")).contains(type);
                });
                assertThat(directory.typeOf(freshCode(new Random(seed + 1), generated.rows()))).isEmpty();
            } else {
                assertThatThrownBy(() -> new ClasspathCarrierDirectory(resource))
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining(resource)
                        .hasMessageContaining(", line " + generated.firstBadLine() + ":");
            }
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private record GeneratedFile(String content, Map<String, CarrierType> rows, int firstBadLine) {
    }

    private static GeneratedFile generate(Random random) {
        List<String> lines = new ArrayList<>();
        Map<String, CarrierType> validRows = new LinkedHashMap<>();
        int firstBadLine = 0;

        if (random.nextInt(4) == 0) {
            lines.add("");
        }
        lines.add(random.nextBoolean() ? "code,name,type" : " CODE , Name , Type ");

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
                String code = freshCode(random, validRows);
                CarrierType type = CarrierType.values()[random.nextInt(CarrierType.values().length)];
                if (firstBadLine == 0) {
                    validRows.put(code, type);
                }
                row = decorate(random, code, "Carrier " + code, type.name());
            }
            lines.add(row);
        }
        return new GeneratedFile(String.join("\n", lines) + (random.nextBoolean() ? "\n" : ""), validRows, firstBadLine);
    }

    /** An offending row; a duplicate is only possible once a valid row exists. */
    private static String invalidRow(Random random, Map<String, CarrierType> validRows) {
        int kinds = validRows.isEmpty() ? 5 : 6;
        String fresh = freshCode(random, validRows);
        String type = random.nextBoolean() ? "BUDGET" : "FULL_SERVICE";
        return switch (random.nextInt(kinds)) {
            case 0 -> random.nextBoolean() ? fresh + ",Name" : fresh + ",Name,BUDGET,extra";
            case 1 -> BAD_CODE[random.nextInt(BAD_CODE.length)] + ",Name," + type;
            case 2 -> fresh + "," + (random.nextBoolean() ? "" : "   ") + "," + type;
            case 3 -> fresh + ",Name," + BAD_TYPE[random.nextInt(BAD_TYPE.length)];
            case 4 -> ",,";
            default -> {
                String taken = new ArrayList<>(validRows.keySet()).get(random.nextInt(validRows.size()));
                yield decorate(random, taken, "Other name", type);
            }
        };
    }

    private static String decorate(Random random, String code, String name, String type) {
        String c = random.nextBoolean() ? code : code.toLowerCase(Locale.ROOT);
        String t = random.nextBoolean() ? type : type.toLowerCase(Locale.ROOT);
        return (random.nextBoolean() ? " " : "") + c + (random.nextBoolean() ? " " : "") + "," + name + ","
                + t + (random.nextBoolean() ? " " : "");
    }

    private static String freshCode(Random random, Map<String, CarrierType> taken) {
        String code;
        do {
            int length = 2 + random.nextInt(2);
            StringBuilder builder = new StringBuilder();
            for (int i = 0; i < length; i++) {
                builder.append(ALPHANUMERIC.charAt(random.nextInt(ALPHANUMERIC.length())));
            }
            code = builder.toString();
        } while (taken.containsKey(code));
        return code;
    }

    private static Path classpathRoot() throws URISyntaxException, IOException {
        return Path.of(ClasspathCarrierDirectoryPropertyTest.class.getProtectionDomain().getCodeSource()
                .getLocation().toURI());
    }
}
