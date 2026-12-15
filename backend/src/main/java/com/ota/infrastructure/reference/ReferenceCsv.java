package com.ota.infrastructure.reference;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Reads a small reference CSV from the classpath: checks the header, skips blank lines and splits each row, keeping
 * the file and line number so that a directory can report exactly where a bad value is.
 */
final class ReferenceCsv {

    private ReferenceCsv() {
    }

    /** One data row with its position in the file. */
    record Row(String file, int lineNumber, String line, String[] fields) {

        /** Fails unless the row has exactly {@code expected} comma-separated fields. */
        void requireFieldCount(int expected) {
            if (fields.length != expected) {
                throw fail("expected " + expected + " fields but found " + fields.length + " in '" + line + "'");
            }
        }

        /** Builds the error that names the file and line of this row. */
        IllegalStateException fail(String message) {
            return new IllegalStateException(file + ", line " + lineNumber + ": " + message);
        }
    }

    /**
     * Reads the classpath resource and returns its data rows.
     *
     * @param kind human name of the file, used in error messages (for example "Airport")
     * @param header expected header, compared ignoring case and spaces
     */
    static List<Row> read(String kind, String resourcePath, String header) {
        try (InputStream stream = ReferenceCsv.class.getClassLoader().getResourceAsStream(resourcePath)) {
            if (stream == null) {
                throw new IllegalStateException(kind + " file not found on the classpath: " + resourcePath);
            }
            return parse(resourcePath, new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8)), header);
        } catch (IOException e) {
            throw new IllegalStateException(
                    "Cannot read " + kind.toLowerCase(Locale.ROOT) + " file " + resourcePath + ": " + e.getMessage(), e);
        }
    }

    private static List<Row> parse(String file, BufferedReader reader, String header) throws IOException {
        List<Row> rows = new ArrayList<>();
        boolean headerSeen = false;
        int lineNumber = 0;
        String line;
        while ((line = reader.readLine()) != null) {
            lineNumber++;
            if (line.isBlank()) {
                continue;
            }
            if (!headerSeen) {
                requireHeader(file, lineNumber, line, header);
                headerSeen = true;
            } else {
                rows.add(new Row(file, lineNumber, line, line.split(",", -1)));
            }
        }
        if (!headerSeen) {
            throw new IllegalStateException(file + ": missing header '" + header + "'");
        }
        return rows;
    }

    private static void requireHeader(String file, int lineNumber, String line, String header) {
        if (!header.equals(line.strip().toLowerCase(Locale.ROOT).replace(" ", ""))) {
            throw new IllegalStateException(
                    file + ", line " + lineNumber + ": expected header '" + header + "' but was '" + line + "'");
        }
    }
}
