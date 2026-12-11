package com.ota.mock.infrastructure.format;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ota.mock.domain.Money;
import com.ota.mock.domain.ProviderId;
import com.ota.mock.domain.ProviderOffer;
import com.ota.mock.domain.Segment;
import java.io.StringReader;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Property 10: every Flight element is at least three element levels below the XML document root. */
class XmlWriterNestingPropertyTest {

    private static final int CASES = 200;
    private static final int MIN_DEPTH = 3;

    /** Edge-case seeds first, then a fixed pseudo-random sequence so runs are reproducible. */
    static Stream<Long> seeds() {
        SplittableRandom random = new SplittableRandom(20260110L);
        return Stream.concat(Stream.of(0L, 1L, -1L, 42L, Long.MAX_VALUE, Long.MIN_VALUE),
                LongStream.generate(random::nextLong).limit(CASES).boxed());
    }

    /**
     * Feature: 001_mock_provider_service, Property 10: XML segments are deeply nested
     * <p><b>Validates: Requirements 6.3</b>
     */
    @ParameterizedTest(name = "Feature: 001_mock_provider_service, Property 10: XML segments are deeply nested [seed={0}]")
    @MethodSource("seeds")
    void flightElementsAreDeeplyNested(long seed) throws XMLStreamException {
        List<ProviderOffer> offers = offers(new SplittableRandom(seed));
        String message = "seed=" + seed;

        String xml = new XmlFlightWriter().write(offers);
        List<Integer> flightDepths = flightDepths(xml);

        int expectedFlights = offers.stream().mapToInt(offer -> offer.segments().size()).sum();
        assertEquals(expectedFlights, flightDepths.size(), message + ": Flight element count in " + xml);
        assertTrue(flightDepths.stream().allMatch(depth -> depth >= MIN_DEPTH),
                message + ": Flight depths " + flightDepths + " must all be >= " + MIN_DEPTH);
    }

    /** Depth of each Flight element below the root element (the root itself is depth 0). */
    private static List<Integer> flightDepths(String xml) throws XMLStreamException {
        XMLStreamReader reader = XMLInputFactory.newFactory().createXMLStreamReader(new StringReader(xml));
        List<Integer> depths = new ArrayList<>();
        int depth = -1;
        while (reader.hasNext()) {
            int event = reader.next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                depth++;
                if ("Flight".equals(reader.getLocalName())) {
                    depths.add(depth);
                }
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                depth--;
            }
        }
        reader.close();
        return depths;
    }

    private static List<ProviderOffer> offers(SplittableRandom random) {
        int count = random.nextInt(1, 6); // non-empty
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
        return new Segment(carrier, "Air " + code(random, 4), carrier + random.nextInt(1, 10_000),
                code(random, 3), code(random, 3), departure, arrival);
    }

    private static String code(SplittableRandom random, int length) {
        return random.ints(length, 'A', 'Z' + 1)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
    }
}
