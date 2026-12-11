package com.ota.mock.infrastructure.format;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ota.mock.domain.Money;
import com.ota.mock.domain.ProviderId;
import com.ota.mock.domain.ProviderOffer;
import com.ota.mock.domain.Segment;
import java.io.StringReader;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

/** Property 9: parsing the XML writer output with an independent reader (JDK DOM) yields the input offers. */
class XmlWriterRoundTripPropertyTest {

    private static final int CASES = 200;
    private static final DateTimeFormatter COMPACT =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmm'Z'");

    /** Markup characters, quotes and non-ASCII. No XML-illegal control characters and no CR (XML parsers normalise it). */
    private static final List<String> HOSTILE_NAMES = List.of(
            "Air <One>", "A > B Air", "Fish & Chips Air", "Air \"Quoted\" Lines", "Air 'Single' Lines",
            "</Airline><x/>", "&amp; &lt; &#65;", "<![CDATA[x]]>", "]]> Air", "Ünï-cödé Ängel Ðir", "航空公司",
            "Emoji \uD83D\uDE80 Air", "Tab\tAir", "Line\nBreak Air", "  padded  ", "a,b|c:d%e", "");

    /** Edge-case seeds first, then a fixed pseudo-random sequence so runs are reproducible. */
    static Stream<Long> seeds() {
        SplittableRandom random = new SplittableRandom(20260109L);
        return Stream.concat(Stream.of(0L, 1L, -1L, 42L, Long.MAX_VALUE, Long.MIN_VALUE),
                LongStream.generate(random::nextLong).limit(CASES).boxed());
    }

    /**
     * Feature: 001_mock_provider_service, Property 9: XML writer round trip
     * <p><b>Validates: Requirements 4.4, 4.5, 6.1, 6.4, 6.5</b>
     */
    @ParameterizedTest(name = "Feature: 001_mock_provider_service, Property 9: XML writer round trip [seed={0}]")
    @MethodSource("seeds")
    void xmlOutputRoundTrips(long seed) throws Exception {
        List<ProviderOffer> offers = offers(new SplittableRandom(seed));
        String message = "seed=" + seed;

        String xml = new XmlFlightWriter().write(offers);
        Document document = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new InputSource(new StringReader(xml))); // throws if not well-formed / not a single root

        Element root = document.getDocumentElement();
        assertEquals("FlightSearchResponse", root.getTagName(), message + ": root element");
        List<Element> results = children(single(root, "Results", message), "Result");
        assertEquals(offers.size(), results.size(), message + ": offer count");

        List<ProviderOffer> actual = IntStream.range(0, offers.size())
                .mapToObj(i -> rebuild(offers.get(i).provider(), results.get(i), message + " offer#" + i))
                .toList();
        IntStream.range(0, offers.size())
                .forEach(i -> assertEquals(offers.get(i), actual.get(i), message + " offer#" + i));
    }

    private static ProviderOffer rebuild(ProviderId provider, Element result, String message) {
        Element total = single(single(result, "Fare", message), "Total", message);
        Money price = new Money(
                new BigDecimal(total.getAttribute("minor")).movePointLeft(2), total.getAttribute("currency"));
        List<Element> slices = children(single(result, "Journey", message), "Slice");
        List<Segment> segments = new ArrayList<>();
        IntStream.range(0, slices.size()).forEach(i -> {
            Element slice = slices.get(i);
            assertEquals(Integer.toString(i + 1), slice.getAttribute("seq"), message + ": slice seq");
            segments.add(segment(single(slice, "Flight", message), message + " slice#" + i));
        });
        return new ProviderOffer(provider, result.getAttribute("ref"), segments, price);
    }

    private static Segment segment(Element flight, String message) {
        Element airline = single(flight, "Airline", message);
        Element route = single(flight, "Route", message);
        Element times = single(flight, "Times", message);
        String code = airline.getAttribute("code");
        return new Segment(code, airline.getTextContent(), code + text(flight, "Number", message),
                text(route, "Origin", message), text(route, "Destination", message),
                instant(text(times, "Departure", message)), instant(text(times, "Arrival", message)));
    }

    private static Instant instant(String compact) {
        return LocalDateTime.parse(compact, COMPACT).toInstant(ZoneOffset.UTC);
    }

    private static String text(Element parent, String name, String message) {
        return single(parent, name, message).getTextContent();
    }

    private static Element single(Element parent, String name, String message) {
        List<Element> found = children(parent, name);
        assertEquals(1, found.size(), message + ": expected exactly one <" + name + "> in <" + parent.getTagName() + ">");
        return found.get(0);
    }

    private static List<Element> children(Element parent, String name) {
        List<Element> found = new ArrayList<>();
        for (Node child = parent.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element element && element.getTagName().equals(name)) {
                found.add(element);
            }
        }
        return found;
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
        // The XML format carries minute precision only.
        Instant departure = Instant.ofEpochSecond(random.nextLong(0, 66_666_666L) * 60);
        Instant arrival = departure.plusSeconds(random.nextLong(1, 20 * 60) * 60);
        return new Segment(carrier, HOSTILE_NAMES.get(random.nextInt(HOSTILE_NAMES.size())),
                carrier + random.nextInt(1, 10_000), code(random, 3), code(random, 3), departure, arrival);
    }

    private static String code(SplittableRandom random, int length) {
        return random.ints(length, 'A', 'Z' + 1)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
    }
}
