package com.ota.infrastructure.provider;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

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

    @Override
    public List<ProviderOffer> parse(String payload) {
        List<CsvRecord> records = withoutTrailingBlankRecords(readRecords(payload));
        if (records.isEmpty()) {
            throw support.malformed(null, "empty payload, expected header " + String.join(",", HEADER), null);
        }
        CsvRecord header = records.getFirst();
        if (!header.fields().equals(HEADER)) {
            throw support.invalid(header.location(), "header", String.join(",", header.fields()), null);
        }
        return records.stream().skip(1).map(this::toOffer).toList();
    }

    private static List<CsvRecord> withoutTrailingBlankRecords(List<CsvRecord> records) {
        int end = records.size();
        while (end > 0 && records.get(end - 1).fields().equals(List.of(""))) {
            end--;
        }
        return records.subList(0, end);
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
    private List<CsvRecord> readRecords(String payload) {
        List<CsvRecord> records = new ArrayList<>();
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        int line = 1;
        int recordLine = 1;
        boolean quoted = false;      // currently inside a quoted section
        boolean wasQuoted = false;   // the current field started with a quote
        boolean hasContent = false;  // anything read for the current record
        int n = payload.length();
        for (int i = 0; i < n; i++) {
            char c = payload.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < n && payload.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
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
                    if (c == '\r' && i + 1 < n && payload.charAt(i + 1) == '\n') {
                        i++;
                    }
                    if (hasContent || field.length() > 0) {
                        fields.add(field.toString());
                        records.add(new CsvRecord(recordLine, fields));
                    } else {
                        // A blank line is a record with a single empty field.
                        records.add(new CsvRecord(recordLine, List.of("")));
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
            records.add(new CsvRecord(recordLine, fields));
        }
        return records;
    }
}
