package com.ota.infrastructure.provider;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

import com.ota.domain.FlightSegment;
import com.ota.domain.Money;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;

/**
 * Parses the Gamma format: header {@code ref,total,ccy,segments}, then one RFC 4180 record per itinerary.
 * The {@code segments} field joins segments with {@code |} and their parts with {@code :}, in the order
 * flight number, carrier name, origin, destination, departure and arrival epoch seconds. Each part is
 * percent-decoded. Gamma has no carrier code field, so it is the first two characters of the flight number.
 * Errors are located by the line on which the offending record starts.
 */
public final class GammaCsvParser implements ProviderPayloadParser {

    private static final List<String> HEADER = List.of("ref", "total", "ccy", "segments");
    private static final int PART_COUNT = 6;
    private static final int CARRIER_CODE_LENGTH = 2;

    private final ParsingSupport support = new ParsingSupport(ProviderId.GAMMA);

    @Override
    public ProviderId providerId() {
        return ProviderId.GAMMA;
    }

    /** Reads one record at a time and emits each offer as soon as its record is complete. */
    @Override
    public void parse(InputStream body, Consumer<ProviderOffer> sink) {
        var reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8));
        var state = new RecordState(sink);
        try {
            readRecords(reader, state::accept);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        state.finish();
    }

    /**
     * Receives records in order. Blank records are held back: trailing ones are ignored, and any that is
     * followed by a real record is processed in its place so it is reported as before.
     */
    private final class RecordState {
        private final Consumer<ProviderOffer> sink;
        private final List<CsvRecord> pendingBlanks = new ArrayList<>();
        private boolean headerSeen;

        RecordState(Consumer<ProviderOffer> sink) {
            this.sink = sink;
        }

        void accept(CsvRecord record) {
            if (record.fields().equals(List.of(""))) {
                pendingBlanks.add(record);
                return;
            }
            pendingBlanks.forEach(this::handle);
            pendingBlanks.clear();
            handle(record);
        }

        void finish() {
            if (!headerSeen) {
                throw support.malformed(null, "empty payload, expected header " + String.join(",", HEADER), null);
            }
        }

        private void handle(CsvRecord record) {
            if (!headerSeen) {
                if (!record.fields().equals(HEADER)) {
                    throw support.invalid(record.location(), "header", String.join(",", record.fields()), null);
                }
                headerSeen = true;
                return;
            }
            sink.accept(toOffer(record));
        }
    }

    private ProviderOffer toOffer(CsvRecord record) {
        String location = record.location();
        if (record.fields().size() != HEADER.size()) {
            throw support.malformed(location,
                    "expected %d fields but found %d".formatted(HEADER.size(), record.fields().size()), null);
        }
        String ref = support.require(record.fields().get(0), location, "ref");
        String total = support.require(record.fields().get(1), location, "total");
        String currency = support.require(record.fields().get(2), location, "ccy");
        String segments = support.require(record.fields().get(3), location, "segments");

        BigDecimal amount = support.convert(location, "total", total, () -> new BigDecimal(total));
        Money price = support.build(location + " (" + ref + ")", () -> new Money(amount, currency));
        List<FlightSegment> flightSegments = Arrays.stream(segments.split("\\|", -1))
                .map(segment -> toSegment(segment, location))
                .toList();
        return support.build(location + " (" + ref + ")",
                () -> new ProviderOffer(ProviderId.GAMMA, ref, flightSegments, price));
    }

    private FlightSegment toSegment(String segment, String location) {
        String[] parts = segment.split(":", -1);
        if (parts.length != PART_COUNT) {
            throw support.invalid(location, "segment", segment,
                    new IllegalArgumentException("expected %d parts but found %d".formatted(PART_COUNT, parts.length)));
        }
        List<String> decoded = Arrays.stream(parts)
                .map(part -> support.convert(location, "segment", part, () -> percentDecode(part)))
                .toList();
        String flightNumber = decoded.get(0);
        if (flightNumber.length() < CARRIER_CODE_LENGTH) {
            throw support.invalid(location, "flight number", flightNumber,
                    new IllegalArgumentException("shorter than the %d-character carrier code"
                            .formatted(CARRIER_CODE_LENGTH)));
        }
        String carrierCode = flightNumber.substring(0, CARRIER_CODE_LENGTH);
        Instant departure = epoch(decoded.get(4), location, "departure");
        Instant arrival = epoch(decoded.get(5), location, "arrival");
        return support.build(location, () -> new FlightSegment(carrierCode, decoded.get(1), flightNumber,
                decoded.get(2), decoded.get(3), departure, arrival));
    }

    private Instant epoch(String value, String location, String field) {
        return support.convert(location, field, value, () -> Instant.ofEpochSecond(Long.parseLong(value)));
    }

    /** Decodes {@code %XX} escapes as UTF-8 bytes. Other characters pass through unchanged. */
    private static String percentDecode(String part) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(part.length());
        int i = 0;
        while (i < part.length()) {
            int codePoint = part.codePointAt(i);
            if (codePoint == '%') {
                if (i + 2 >= part.length()) {
                    throw new IllegalArgumentException("incomplete percent escape in '" + part + "'");
                }
                int high = Character.digit(part.charAt(i + 1), 16);
                int low = Character.digit(part.charAt(i + 2), 16);
                if (high < 0 || low < 0) {
                    throw new IllegalArgumentException("invalid percent escape '" + part.substring(i, i + 3) + "'");
                }
                out.write(high << 4 | low);
                i += 3;
            } else {
                out.writeBytes(new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8));
                i += Character.charCount(codePoint);
            }
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    private record CsvRecord(int line, List<String> fields) {
        String location() {
            return "line " + line;
        }
    }

    /** RFC 4180 reader: quoted fields, doubled quotes, line breaks inside quotes, {@code \n} or {@code \r\n}. */
    private void readRecords(BufferedReader in, Consumer<CsvRecord> records) throws IOException {
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        int line = 1;
        int recordLine = 1;
        boolean quoted = false;      // currently inside a quoted section
        boolean wasQuoted = false;   // the current field started with a quote
        boolean hasContent = false;  // anything read for the current record
        int next;
        while ((next = in.read()) >= 0) {
            char c = (char) next;
            if (quoted) {
                if (c == '"') {
                    if (consumeIf(in, '"')) {
                        field.append('"');
                    } else {
                        quoted = false;
                    }
                } else {
                    if (c == '\n') {
                        line++;
                    }
                    field.append(c);
                }
                continue;
            }
            switch (c) {
                case '"' -> {
                    if (field.length() > 0 || wasQuoted) {
                        throw support.malformed("line " + line, "unexpected quote inside a field", null);
                    }
                    quoted = true;
                    wasQuoted = true;
                    hasContent = true;
                }
                case ',' -> {
                    fields.add(field.toString());
                    field.setLength(0);
                    wasQuoted = false;
                    hasContent = true;
                }
                case '\r', '\n' -> {
                    if (c == '\r') {
                        consumeIf(in, '\n');
                    }
                    if (hasContent || field.length() > 0) {
                        fields.add(field.toString());
                        records.accept(new CsvRecord(recordLine, fields));
                    } else {
                        // A blank line is a record with a single empty field.
                        records.accept(new CsvRecord(recordLine, List.of("")));
                    }
                    fields = new ArrayList<>();
                    field.setLength(0);
                    wasQuoted = false;
                    hasContent = false;
                    line++;
                    recordLine = line;
                }
                default -> {
                    if (wasQuoted) {
                        throw support.malformed("line " + line, "unexpected character after closing quote", null);
                    }
                    field.append(c);
                    hasContent = true;
                }
            }
        }
        if (quoted) {
            throw support.malformed("line " + recordLine, "unterminated quoted field", null);
        }
        if (hasContent || field.length() > 0) {
            fields.add(field.toString());
            records.accept(new CsvRecord(recordLine, fields));
        }
    }

    /** Consumes the next character only when it is {@code expected}. */
    private static boolean consumeIf(BufferedReader in, char expected) throws IOException {
        in.mark(1);
        if (in.read() == expected) {
            return true;
        }
        in.reset();
        return false;
    }
}
