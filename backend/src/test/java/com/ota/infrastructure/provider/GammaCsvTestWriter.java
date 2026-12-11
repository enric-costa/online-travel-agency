package com.ota.infrastructure.provider;

import com.ota.domain.FlightSegment;
import com.ota.domain.ProviderOffer;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Test-only writer for the Gamma wire format: header {@code ref,total,ccy,segments}, then one RFC 4180 record per
 * itinerary. Segments are joined by {@code |}, their parts by {@code :} (flight number, carrier name, origin,
 * destination, departure and arrival epoch seconds). Reserved ASCII characters inside a part are percent-encoded.
 * Lines end with {@code \n}. Independent of the production parser.
 */
public final class GammaCsvTestWriter {

    private static final String HEADER = "ref,total,ccy,segments";
    private static final String RESERVED = "%|:,\r\n";

    private GammaCsvTestWriter() {
    }

    public static String write(List<ProviderOffer> offers) {
        return write(offers, UnaryOperator.identity());
    }

    /**
     * @param codeRewrite applied to airport codes, e.g. to lower-case them. The carrier code is not a field of
     *                    this format; it is the start of the flight number, which is written unchanged.
     */
    public static String write(List<ProviderOffer> offers, UnaryOperator<String> codeRewrite) {
        return Stream.concat(Stream.of(HEADER), offers.stream().map(offer -> record(offer, codeRewrite)))
                .collect(Collectors.joining("\n", "", "\n"));
    }

    private static String record(ProviderOffer offer, UnaryOperator<String> codeRewrite) {
        String segments = offer.segments().stream()
                .map(segment -> segment(segment, codeRewrite))
                .collect(Collectors.joining("|"));
        return Stream.of(offer.offerId(), offer.price().amount().toPlainString(), offer.price().currency(), segments)
                .map(GammaCsvTestWriter::quote)
                .collect(Collectors.joining(","));
    }

    private static String segment(FlightSegment segment, UnaryOperator<String> codeRewrite) {
        return Stream.of(segment.flightNumber(), segment.carrierName(),
                        codeRewrite.apply(segment.origin()), codeRewrite.apply(segment.destination()),
                        Long.toString(segment.departure().getEpochSecond()),
                        Long.toString(segment.arrival().getEpochSecond()))
                .map(GammaCsvTestWriter::percentEncode)
                .collect(Collectors.joining(":"));
    }

    private static String percentEncode(String part) {
        StringBuilder out = new StringBuilder(part.length());
        part.chars().forEach(c -> {
            if (RESERVED.indexOf(c) >= 0) {
                out.append('%').append("%02X".formatted(c));
            } else {
                out.append((char) c);
            }
        });
        return out.toString();
    }

    private static String quote(String field) {
        boolean needsQuotes = field.chars().anyMatch(c -> c == ',' || c == '"' || c == '\r' || c == '\n');
        return needsQuotes ? '"' + field.replace("\"", "\"\"") + '"' : field;
    }
}
