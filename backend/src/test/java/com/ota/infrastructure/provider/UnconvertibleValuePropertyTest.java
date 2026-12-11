package com.ota.infrastructure.provider;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ProviderParsingException;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Property 8: replacing one typed value (instant, price, epoch seconds, minor units, seq) in one offer of a
 * serialised payload by a value that cannot be converted makes the parser reject the whole payload with a
 * {@link ProviderParsingException} that carries the provider id and names the field and the offending value.
 * Nothing is returned, because the parser throws instead of yielding the offers it could read.
 *
 * <p>Validates: Requirements 7.3, 7.4, 7.5, 7.6.
 */
class UnconvertibleValuePropertyTest {

    private static final int CASES = 150;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Values no instant, number or sequence parser accepts. Free of characters special in XML, CSV or Gamma. */
    private static final String[] BAD_INSTANTS = {"not-an-instant", "2026-13-45T25:61:00Z", "2026-02-30T10:00:00Z",
            "yesterday", "12/31/2026"};
    private static final String[] BAD_NUMBERS = {"abc", "12.5.0", "1e", "twelve", "--7", "0x1F"};

    static Stream<Long> seeds() {
        return LongStream.rangeClosed(1, CASES).boxed();
    }

    @ParameterizedTest(name = "Feature: 002_provider_adapters, Property 8: An unconvertible value fails the whole "
            + "payload [Alpha, seed={0}]")
    @MethodSource("seeds")
    void alphaRejectsUnconvertibleValue(long seed) {
        Random random = new Random(seed);
        List<ProviderOffer> offers = new OfferGenerator(seed).offers(ProviderId.ALPHA, 1, 5);
        ArrayNode root = (ArrayNode) JSON.readTree(AlphaJsonTestWriter.write(offers));
        ObjectNode offer = (ObjectNode) root.get(random.nextInt(root.size()));
        ObjectNode leg = (ObjectNode) offer.get("legs").get(random.nextInt(offer.get("legs").size()));

        String field;
        String bad;
        switch (random.nextInt(3)) {
            case 0 -> {
                field = "departs";
                bad = pick(random, BAD_INSTANTS);
                leg.put(field, bad);
            }
            case 1 -> {
                field = "arrives";
                bad = pick(random, BAD_INSTANTS);
                leg.put(field, bad);
            }
            default -> {
                field = "amount";
                bad = pick(random, BAD_NUMBERS);
                ((ObjectNode) offer.get("price")).put(field, bad);
            }
        }

        assertRejected(seed, ProviderId.ALPHA, new AlphaJsonParser(), JSON.writeValueAsString(root), field, bad);
    }

    @ParameterizedTest(name = "Feature: 002_provider_adapters, Property 8: An unconvertible value fails the whole "
            + "payload [Beta, seed={0}]")
    @MethodSource("seeds")
    void betaRejectsUnconvertibleValue(long seed) throws Exception {
        Random random = new Random(seed);
        List<ProviderOffer> offers = new OfferGenerator(seed).offers(ProviderId.BETA, 1, 5);
        Document document = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new InputSource(new StringReader(BetaXmlTestWriter.write(offers))));
        Element result = (Element) document.getElementsByTagName("Result").item(random.nextInt(offers.size()));

        String field;
        String bad;
        switch (random.nextInt(4)) {
            case 0 -> {
                field = "Times/Departure";
                bad = pick(random, BAD_INSTANTS);
                setText(random, result, "Departure", bad);
            }
            case 1 -> {
                field = "Times/Arrival";
                bad = pick(random, BAD_INSTANTS);
                setText(random, result, "Arrival", bad);
            }
            case 2 -> {
                field = "@minor";
                bad = pick(random, BAD_NUMBERS);
                ((Element) result.getElementsByTagName("Total").item(0)).setAttribute("minor", bad);
            }
            default -> {
                field = "@seq";
                bad = pick(random, BAD_NUMBERS);
                NodeList slices = result.getElementsByTagName("Slice");
                ((Element) slices.item(random.nextInt(slices.getLength()))).setAttribute("seq", bad);
            }
        }

        assertRejected(seed, ProviderId.BETA, new BetaXmlParser(), serialise(document), field, bad);
    }

    @ParameterizedTest(name = "Feature: 002_provider_adapters, Property 8: An unconvertible value fails the whole "
            + "payload [Gamma, seed={0}]")
    @MethodSource("seeds")
    void gammaRejectsUnconvertibleValue(long seed) {
        Random random = new Random(seed);
        List<ProviderOffer> offers = new OfferGenerator(seed).offers(ProviderId.GAMMA, 1, 5);
        // The writer percent-encodes line breaks and commas inside parts, so every record is one line of
        // exactly four comma-separated fields, and every segment has six colon-separated parts.
        List<String> lines = new ArrayList<>(List.of(GammaCsvTestWriter.write(offers).split("\n")));
        int lineIndex = 1 + random.nextInt(offers.size());
        // ref, total and currency are never quoted; the segments field is quoted when a name holds a double quote.
        String[] fields = lines.get(lineIndex).split(",", 4);

        String field;
        String bad;
        if (random.nextInt(3) == 0) {
            field = "total";
            bad = pick(random, BAD_NUMBERS);
            fields[1] = bad;
        } else {
            boolean quoted = fields[3].endsWith("\"");
            String body = quoted ? fields[3].substring(0, fields[3].length() - 1) : fields[3];
            String[] segments = body.split("\\|", -1);
            int segmentIndex = random.nextInt(segments.length);
            String[] parts = segments[segmentIndex].split(":", -1);
            boolean departure = random.nextBoolean();
            field = departure ? "departure" : "arrival";
            bad = pick(random, BAD_NUMBERS);
            parts[departure ? 4 : 5] = bad;
            segments[segmentIndex] = String.join(":", parts);
            fields[3] = String.join("|", segments) + (quoted ? "\"" : "");
        }
        lines.set(lineIndex, String.join(",", fields));

        assertRejected(seed, ProviderId.GAMMA, new GammaCsvParser(), String.join("\n", lines) + "\n", field, bad);
    }

    private static void assertRejected(long seed, ProviderId provider, ProviderPayloadParser parser, String payload,
                                       String field, String badValue) {
        // assertThatThrownBy proves that no partial list is returned: the call yields an exception, not offers.
        assertThatThrownBy(() -> parser.parse(payload))
                .as("seed=%d, field=%s, value=%s", seed, field, badValue)
                .isInstanceOfSatisfying(ProviderParsingException.class, e -> {
                    assertThat(e.provider()).isEqualTo(provider);
                    assertThat(e.getMessage()).contains(provider.name()).contains(field).contains(badValue);
                });
    }

    /** Sets the text of the {@code index}-th element with the given tag inside the result, chosen at random. */
    private static void setText(Random random, Element result, String tag, String text) {
        NodeList nodes = result.getElementsByTagName(tag);
        nodes.item(random.nextInt(nodes.getLength())).setTextContent(text);
    }

    private static String serialise(Document document) throws Exception {
        var transformer = TransformerFactory.newInstance().newTransformer();
        transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
        StringWriter out = new StringWriter();
        transformer.transform(new DOMSource(document), new StreamResult(out));
        return out.toString();
    }

    private static String pick(Random random, String[] values) {
        return values[random.nextInt(values.length)];
    }
}
