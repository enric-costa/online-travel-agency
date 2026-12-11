package com.ota.mock.infrastructure.format;

import com.ota.mock.domain.ProviderOffer;
import com.ota.mock.domain.Segment;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Gamma format: a header line followed by one line per itinerary, with epoch-second times and the price as a
 * two-decimal string. Segments are joined by {@code |} and their parts by {@code :}; reserved characters inside a
 * part are percent-encoded, then RFC 4180 quoting is applied to each field. Lines end with {@code \n}, and an
 * empty list is written as the header line only.
 */
public final class CsvFlightWriter implements FlightFormatWriter {

    private static final String HEADER = "ref,total,ccy,segments";
    private static final String RESERVED = "%|:,\r\n";

    @Override
    public String contentType() {
        return "text/csv";
    }

    @Override
    public String write(List<ProviderOffer> offers) {
        return Stream.concat(Stream.of(HEADER), offers.stream().map(this::record))
                .collect(Collectors.joining("\n", "", "\n"));
    }

    private String record(ProviderOffer offer) {
        String segments = offer.segments().stream().map(this::segment).collect(Collectors.joining("|"));
        return Stream.of(offer.offerId(), offer.price().amount().toPlainString(), offer.price().currency(), segments)
                .map(CsvFlightWriter::quote)
                .collect(Collectors.joining(","));
    }

    private String segment(Segment segment) {
        return Stream.of(segment.flightNumber(), segment.carrierName(), segment.origin(), segment.destination(),
                        Long.toString(segment.departure().getEpochSecond()),
                        Long.toString(segment.arrival().getEpochSecond()))
                .map(CsvFlightWriter::percentEncode)
                .collect(Collectors.joining(":"));
    }

    /** Percent-encodes the characters that would otherwise be read as separators. All of them are ASCII. */
    private static String percentEncode(String part) {
        StringBuilder out = new StringBuilder(part.length());
        part.chars().forEach(c -> {
            if (RESERVED.indexOf(c) >= 0) {
                out.append('%').append(String.format("%02X", c));
            } else {
                out.append((char) c);
            }
        });
        return out.toString();
    }

    /** RFC 4180: quote a field containing a comma, quote or line break, doubling embedded quotes. */
    private static String quote(String field) {
        boolean needsQuotes = field.chars().anyMatch(c -> c == ',' || c == '"' || c == '\r' || c == '\n');
        return needsQuotes ? '"' + field.replace("\"", "\"\"") + '"' : field;
    }
}
