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
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Property 12: the CSV has one logical record per offer after the header, with all its segments in that record. */
class CsvWriterRecordCountPropertyTest {

    private static final int CASES = 200;

    private static final List<String> HOSTILE_NAMES = List.of(
            "Air, Comma", "Air \"Quoted\" Lines", "Line\nBreak Air", "Carriage\r\nReturn Air", "Lone\rCR Air",
            "Pipe|Air", "Colon:Air", "Percent%Air", "a,b|c:d%e\n\"x\"", "\n", ",", "\"", "Ünï-cödé Air", "");

    /** Edge-case seeds first, then a fixed pseudo-random sequence so runs are reproducible. */
    static Stream<Long> seeds() {
        SplittableRandom random = new SplittableRandom(20260112L);
        return Stream.concat(Stream.of(0L, 1L, -1L, 42L, Long.MAX_VALUE, Long.MIN_VALUE),
                LongStream.generate(random::nextLong).limit(CASES).boxed());
    }

    /**
     * Feature: 001_mock_provider_service, Property 12: CSV has one line per itinerary
     * <p><b>Validates: Requirements 7.3</b>
     */
    @ParameterizedTest(name = "Feature: 001_mock_provider_service, Property 12: CSV has one line per itinerary [seed={0}]")
    @MethodSource("seeds")
    void csvHasOneRecordPerOffer(long seed) {
        List<ProviderOffer> offers = offers(new SplittableRandom(seed));
        String message = "seed=" + seed;

        String csv = new CsvFlightWriter().write(offers);
        List<String> records = splitRecords(csv);

        assertEquals(offers.size() + 1, records.size(), message + ": header plus one record per offer in " + csv);
        IntStream.range(0, offers.size()).forEach(i -> {
            List<String> fields = splitFields(records.get(i + 1));
            String where = message + " offer#" + i;
            assertEquals(4, fields.size(), where + ": field count in " + records.get(i + 1));
            assertEquals(offers.get(i).offerId(), fields.get(0), where + ": offer id");
            assertEquals(offers.get(i).segments().size(), fields.get(3).split("\\|", -1).length,
                    where + ": segments in a single record");
        });
    }

    /** RFC 4180 record splitter: a line break ends a record only outside double quotes. */
    private static List<String> splitRecords(String csv) {
        List<String> records = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (char c : csv.toCharArray()) {
            if (c == '"') {
                inQuotes = !inQuotes;
            }
            if (!inQuotes && (c == '\n' || c == '\r')) {
                if (c == '\n' && !current.isEmpty() && current.charAt(current.length() - 1) == '\r') {
                    current.setLength(current.length() - 1);
                }
                if (c == '\n') {
                    records.add(current.toString());
                    current.setLength(0);
                    continue;
                }
            }
            current.append(c);
        }
        assertTrue(!inQuotes, "unterminated quoted field");
        if (!current.isEmpty()) {
            records.add(current.toString());
        }
        return records;
    }

    /** Splits one record into unquoted field values; a doubled quote inside quotes is a literal quote. */
    private static List<String> splitFields(String record) {
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < record.length(); i++) {
            char c = record.charAt(i);
            if (inQuotes) {
                if (c == '"' && i + 1 < record.length() && record.charAt(i + 1) == '"') {
                    field.append('"');
                    i++;
                } else if (c == '"') {
                    inQuotes = false;
                } else {
                    field.append(c);
                }
            } else if (c == '"') {
                inQuotes = true;
            } else if (c == ',') {
                fields.add(field.toString());
                field.setLength(0);
            } else {
                field.append(c);
            }
        }
        fields.add(field.toString());
        return fields;
    }

    private static List<ProviderOffer> offers(SplittableRandom random) {
        int count = random.nextInt(0, 8);
        return IntStream.range(0, count).mapToObj(i -> offer(random, i)).toList();
    }

    private static ProviderOffer offer(SplittableRandom random, int index) {
        int segmentCount = random.nextInt(1, 5);
        List<Segment> segments = IntStream.range(0, segmentCount).mapToObj(i -> segment(random)).toList();
        String id = random.nextInt(4) == 0 ? "ID-" + index + "," + pick(random) : "ID-" + index;
        Money price = new Money(BigDecimal.valueOf(random.nextLong(1, 2_000_000), 2), "EUR");
        return new ProviderOffer(ProviderId.GAMMA, id, segments, price);
    }

    private static Segment segment(SplittableRandom random) {
        long departure = random.nextLong(0, 4_000_000_000L);
        return new Segment("IB", pick(random), "IB" + random.nextInt(1000, 9999), "MAD", "BCN",
                Instant.ofEpochSecond(departure), Instant.ofEpochSecond(departure + random.nextLong(600, 50_000)));
    }

    private static String pick(SplittableRandom random) {
        return HOSTILE_NAMES.get(random.nextInt(HOSTILE_NAMES.size()));
    }
}
