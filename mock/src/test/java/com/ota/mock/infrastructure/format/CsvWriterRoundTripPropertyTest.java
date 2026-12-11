package com.ota.mock.infrastructure.format;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ota.mock.domain.Money;
import com.ota.mock.domain.ProviderId;
import com.ota.mock.domain.ProviderOffer;
import com.ota.mock.domain.Segment;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Property 11: parsing the CSV writer output with an independent RFC 4180 reader and the segment decoder yields the
 * input offers in every field the format carries. The format does not carry the provider or the separate carrier
 * code, so the carrier code is checked as the prefix of the flight number.
 */
class CsvWriterRoundTripPropertyTest {

    private static final int CASES = 200;
    private static final String HEADER = "ref,total,ccy,segments";
    private static final Pattern PERCENT_ESCAPE = Pattern.compile("%([0-9A-Fa-f]{2})");

    private static final List<String> HOSTILE_NAMES = List.of(
            "Air, Lines", "Air \"Quoted\" Lines", "\"", "\"\"", ",", ",\"", "Line\nBreak", "Line\r\nBreak", "\r", "\n",
            "Pipe|Air", "Colon:Air", "Percent%Air", "%41", "%", "%%7C", "a,b|c:d%e\"f\ng", "|:%,\r\n\"", "||", "::",
            "Ünï-cödé Ängel", "航空公司", "Emoji \uD83D\uDE80 Air", "  padded  ", "");

    /** Edge-case seeds first, then a fixed pseudo-random sequence so runs are reproducible. */
    static Stream<Long> seeds() {
        SplittableRandom random = new SplittableRandom(20260111L);
        return Stream.concat(Stream.of(0L, 1L, -1L, 42L, Long.MAX_VALUE, Long.MIN_VALUE),
                LongStream.generate(random::nextLong).limit(CASES).boxed());
    }

    /**
     * Feature: 001_mock_provider_service, Property 11: CSV writer round trip
     * <p><b>Validates: Requirements 4.4, 4.5, 7.1, 7.4, 7.5</b>
     */
    @ParameterizedTest(name = "Feature: 001_mock_provider_service, Property 11: CSV writer round trip [seed={0}]")
    @MethodSource("seeds")
    void csvOutputRoundTrips(long seed) {
        List<ProviderOffer> offers = offers(new SplittableRandom(seed));
        String message = "seed=" + seed;

        String csv = new CsvFlightWriter().write(offers);
        List<List<String>> records = parseRfc4180(csv, message);

        assertEquals(List.of("ref", "total", "ccy", "segments"), records.get(0), message + ": header");
        if (offers.isEmpty()) {
            assertEquals(HEADER + "\n", csv, message + ": empty payload is the header line only");
        }
        assertEquals(offers.size() + 1, records.size(), message + ": record count");
        IntStream.range(0, offers.size())
                .forEach(i -> assertOffer(offers.get(i), records.get(i + 1), message + " offer#" + i));
    }

    private static void assertOffer(ProviderOffer expected, List<String> fields, String message) {
        assertEquals(4, fields.size(), message + ": field count");
        assertEquals(expected.offerId(), fields.get(0), message + ": ref");
        assertEquals(expected.price(), new Money(new BigDecimal(fields.get(1)), fields.get(2)), message + ": price");
        assertTrue(fields.get(1).matches("\\d+\\.\\d{2}"), message + ": total is a two-decimal string: " + fields.get(1));

        // The decoded segments field must not contain a raw separator inside a part, so splitting is unambiguous.
        List<String> rawSegments = Arrays.asList(fields.get(3).split("\\|", -1));
        assertEquals(expected.segments().size(), rawSegments.size(), message + ": segment count");
        IntStream.range(0, rawSegments.size()).forEach(i -> {
            Segment actual = decodeSegment(rawSegments.get(i), message + " seg#" + i);
            Segment want = expected.segments().get(i);
            assertEquals(new Carried(want), new Carried(actual), message + " seg#" + i);
            assertTrue(actual.flightNumber().startsWith(want.carrierCode()), message + " seg#" + i + ": carrier prefix");
        });
    }

    /** The fields the CSV format carries for a segment (carrier code is not carried on its own). */
    private record Carried(String flightNumber, String carrierName, String origin, String destination,
                           Instant departure, Instant arrival) {
        Carried(Segment s) {
            this(s.flightNumber(), s.carrierName(), s.origin(), s.destination(), s.departure(), s.arrival());
        }
    }

    /** Segment decoder: parts split on ':' then percent-decoded. Carrier code is taken from the flight number. */
    private static Segment decodeSegment(String raw, String message) {
        String[] parts = raw.split(":", -1);
        assertEquals(6, parts.length, message + ": part count in '" + raw + "'");
        String[] p = Arrays.stream(parts).map(CsvWriterRoundTripPropertyTest::percentDecode).toArray(String[]::new);
        String carrierCode = p[0].substring(0, 2);
        return new Segment(carrierCode, p[1], p[0], p[2], p[3],
                Instant.ofEpochSecond(Long.parseLong(p[4])), Instant.ofEpochSecond(Long.parseLong(p[5])));
    }

    private static String percentDecode(String text) {
        return PERCENT_ESCAPE.matcher(text)
                .replaceAll(m -> java.util.regex.Matcher.quoteReplacement(
                        String.valueOf((char) Integer.parseInt(m.group(1), 16))));
    }

    /** Minimal independent RFC 4180 reader: quoted fields, doubled quotes, CRLF or LF record ends. */
    private static List<List<String>> parseRfc4180(String text, String message) {
        assertTrue(text.endsWith("\n"), message + ": output ends with a line terminator");
        List<List<String>> records = new ArrayList<>();
        List<String> record = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        quoted = false;
                        char next = i + 1 < text.length() ? text.charAt(i + 1) : '\n';
                        assertTrue(next == ',' || next == '\n' || next == '\r',
                                message + ": character after closing quote at " + i);
                    }
                } else {
                    field.append(c);
                }
            } else if (c == '"') {
                assertTrue(field.isEmpty(), message + ": quote inside unquoted field at " + i);
                quoted = true;
            } else if (c == ',') {
                record.add(field.toString());
                field.setLength(0);
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                record.add(field.toString());
                field.setLength(0);
                records.add(record);
                record = new ArrayList<>();
            } else {
                field.append(c);
            }
            i++;
        }
        assertTrue(!quoted, message + ": unterminated quoted field");
        assertTrue(record.isEmpty() && field.isEmpty(), message + ": trailing data without terminator");
        return records;
    }

    private static List<ProviderOffer> offers(SplittableRandom random) {
        int count = random.nextInt(0, 6); // includes the empty list
        return IntStream.range(0, count).mapToObj(i -> offer(random, i)).toList();
    }

    private static ProviderOffer offer(SplittableRandom random, int index) {
        ProviderId provider = ProviderId.values()[random.nextInt(ProviderId.values().length)];
        List<Segment> segments = IntStream.range(0, random.nextInt(1, 4)).mapToObj(i -> segment(random)).toList();
        Money price = new Money(BigDecimal.valueOf(random.nextLong(0, 10_000_000), 2), "EUR");
        return new ProviderOffer(provider, provider + "-" + index + "-" + random.nextInt(10_000), segments, price);
    }

    private static Segment segment(SplittableRandom random) {
        String carrier = code(random, 2);
        Instant departure = Instant.ofEpochSecond(random.nextLong(0, 4_000_000_000L));
        Instant arrival = departure.plusSeconds(random.nextLong(60, 20 * 3600));
        return new Segment(carrier, HOSTILE_NAMES.get(random.nextInt(HOSTILE_NAMES.size())),
                carrier + random.nextInt(1, 10_000), code(random, 3), code(random, 3), departure, arrival);
    }

    private static String code(SplittableRandom random, int length) {
        return random.ints(length, 'A', 'Z' + 1)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
    }
}
