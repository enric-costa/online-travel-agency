package com.ota.infrastructure.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ProviderParsingException;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Property 7: removing one required element, field or attribute from one offer makes the parser reject the whole
 * payload with a {@link ProviderParsingException} that carries the provider id and names the missing item.
 *
 * <p>The payload is manipulated by helpers in this file: a Jackson tree for JSON, a DOM for XML and field
 * blanking for CSV. In the CSV format a field cannot be dropped without shifting the others, so a missing field is
 * an empty one.
 *
 * <p>Validates: Requirements 7.2, 7.4, 7.5, 7.6.
 */
class MissingItemPropertyTest {

    private static final int CASES = 150;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    static Stream<Arguments> seeds() {
        return LongStream.rangeClosed(1, CASES).mapToObj(seed -> Arguments.of(seed));
    }

    // ---------------------------------------------------------------- Alpha

    /** Path of the removed key inside an offer (or a leg when {@code leg} is true) and the name the error must contain. */
    private record JsonItem(boolean leg, String parent, String key) {
    }

    private static final List<JsonItem> ALPHA_ITEMS = List.of(
            new JsonItem(false, null, "id"),
            new JsonItem(false, null, "price"),
            new JsonItem(false, "price", "amount"),
            new JsonItem(false, "price", "currency"),
            new JsonItem(false, null, "legs"),
            new JsonItem(true, null, "carrier"),
            new JsonItem(true, null, "carrierName"),
            new JsonItem(true, null, "flightNo"),
            new JsonItem(true, null, "from"),
            new JsonItem(true, null, "to"),
            new JsonItem(true, null, "departs"),
            new JsonItem(true, null, "arrives"));

    @ParameterizedTest(name = "Feature: 002_provider_adapters, Property 7: A missing required item fails the whole payload"
            + " [Alpha, seed={0}]")
    @MethodSource("seeds")
    void alphaMissingItemFailsTheWholePayload(long seed) {
        Random random = new Random(seed);
        List<ProviderOffer> offers = new OfferGenerator(seed).offers(ProviderId.ALPHA, 1, 5);
        JsonItem item = ALPHA_ITEMS.get((int) (seed % ALPHA_ITEMS.size()));
        ArrayNode root = (ArrayNode) JSON.readTree(AlphaJsonTestWriter.write(offers));
        ObjectNode offer = (ObjectNode) root.get(random.nextInt(root.size()));
        ObjectNode owner = offer;
        if (item.leg()) {
            ArrayNode legs = (ArrayNode) offer.get("legs");
            owner = (ObjectNode) legs.get(random.nextInt(legs.size()));
        } else if (item.parent() != null) {
            owner = (ObjectNode) offer.get(item.parent());
        }
        assertThat(owner.remove(item.key())).as("removed node").isNotNull();

        assertRejected(new AlphaJsonParser(), JSON.writeValueAsString((JsonNode) root), ProviderId.ALPHA, seed,
                item.key());
    }

    // ----------------------------------------------------------------- Beta

    /**
     * @param sliceScope true when {@code path} is relative to a {@code Slice}, false when relative to a {@code Result}
     * @param path       child path under the scope element, empty for the scope element itself
     * @param attribute  attribute to remove, or null
     * @param textOnly   remove only the text content of the element
     * @param token      what the error message must name
     */
    private record XmlItem(boolean sliceScope, String path, String attribute, boolean textOnly, String token) {
    }

    private static final List<XmlItem> BETA_ITEMS = List.of(
            new XmlItem(false, "", "ref", false, "@ref"),
            new XmlItem(false, "Fare", null, false, "Fare/Total"),
            new XmlItem(false, "Fare/Total", null, false, "Fare/Total"),
            new XmlItem(false, "Fare/Total", "currency", false, "@currency"),
            new XmlItem(false, "Fare/Total", "minor", false, "@minor"),
            new XmlItem(true, "", "seq", false, "@seq"),
            new XmlItem(true, "Flight/Airline", "code", false, "Airline/@code"),
            new XmlItem(true, "Flight/Airline", null, false, "Airline/@code"),
            new XmlItem(true, "Flight/Airline", null, true, "Airline"),
            new XmlItem(true, "Flight/Number", null, false, "Number"),
            new XmlItem(true, "Flight/Route", null, false, "Route/Origin"),
            new XmlItem(true, "Flight/Route/Origin", null, false, "Route/Origin"),
            new XmlItem(true, "Flight/Route/Destination", null, false, "Route/Destination"),
            new XmlItem(true, "Flight/Times", null, false, "Times/Departure"),
            new XmlItem(true, "Flight/Times/Departure", null, false, "Times/Departure"),
            new XmlItem(true, "Flight/Times/Arrival", null, false, "Times/Arrival"));

    @ParameterizedTest(name = "Feature: 002_provider_adapters, Property 7: A missing required item fails the whole payload"
            + " [Beta, seed={0}]")
    @MethodSource("seeds")
    void betaMissingItemFailsTheWholePayload(long seed) throws Exception {
        Random random = new Random(seed);
        List<ProviderOffer> offers = new OfferGenerator(seed).offers(ProviderId.BETA, 1, 5);
        XmlItem item = BETA_ITEMS.get((int) (seed % BETA_ITEMS.size()));
        Document document = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new InputSource(new StringReader(BetaXmlTestWriter.write(offers))));
        var results = document.getElementsByTagName("Result");
        Element scope = (Element) results.item(random.nextInt(results.getLength()));
        if (item.sliceScope()) {
            var slices = scope.getElementsByTagName("Slice");
            scope = (Element) slices.item(random.nextInt(slices.getLength()));
        }
        Element target = scope;
        for (String name : item.path().isEmpty() ? new String[0] : item.path().split("/")) {
            target = (Element) target.getElementsByTagName(name).item(0);
        }
        if (item.attribute() != null) {
            assertThat(target.hasAttribute(item.attribute())).isTrue();
            target.removeAttribute(item.attribute());
        } else if (item.textOnly()) {
            while (target.getFirstChild() != null) {
                target.removeChild(target.getFirstChild());
            }
        } else {
            Node parent = target.getParentNode();
            parent.removeChild(target);
        }

        assertRejected(new BetaXmlParser(), serialise(document), ProviderId.BETA, seed, item.token());
    }

    private static String serialise(Document document) throws Exception {
        var transformer = TransformerFactory.newInstance().newTransformer();
        transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
        StringWriter out = new StringWriter();
        transformer.transform(new DOMSource(document), new StreamResult(out));
        return out.toString();
    }

    // ---------------------------------------------------------------- Gamma

    private static final List<String> GAMMA_RECORD_FIELDS = List.of("ref", "total", "ccy", "segments");
    private static final List<String> GAMMA_SEGMENT_PARTS =
            List.of("flight number", "carrierName", "origin", "destination", "departure", "arrival");

    @ParameterizedTest(name = "Feature: 002_provider_adapters, Property 7: A missing required item fails the whole payload"
            + " [Gamma, seed={0}]")
    @MethodSource("seeds")
    void gammaMissingItemFailsTheWholePayload(long seed) {
        Random random = new Random(seed);
        List<ProviderOffer> offers = new OfferGenerator(seed).offers(ProviderId.GAMMA, 1, 5);
        int itemCount = GAMMA_RECORD_FIELDS.size() - 1 + GAMMA_SEGMENT_PARTS.size();
        int item = (int) (seed % itemCount);
        List<List<String>> records = readCsv(GammaCsvTestWriter.write(offers));
        List<String> record = records.get(1 + random.nextInt(offers.size()));
        String token;
        if (item < GAMMA_RECORD_FIELDS.size() - 1) {
            record.set(item, "");
            token = GAMMA_RECORD_FIELDS.get(item);
        } else {
            int part = item - (GAMMA_RECORD_FIELDS.size() - 1);
            String[] segments = record.get(3).split("\\|", -1);
            int segment = random.nextInt(segments.length);
            String[] parts = segments[segment].split(":", -1);
            parts[part] = "";
            segments[segment] = String.join(":", parts);
            record.set(3, String.join("|", segments));
            token = GAMMA_SEGMENT_PARTS.get(part);
        }

        assertRejected(new GammaCsvParser(), writeCsv(records), ProviderId.GAMMA, seed, token);
    }

    /** Minimal RFC 4180 reader for the writer's output (quoted fields, doubled quotes, newlines inside quotes). */
    private static List<List<String>> readCsv(String csv) {
        List<List<String>> records = new ArrayList<>();
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < csv.length(); i++) {
            char c = csv.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < csv.length() && csv.charAt(i + 1) == '"') {
                    field.append('"');
                    i++;
                } else if (c == '"') {
                    quoted = false;
                } else {
                    field.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                fields.add(field.toString());
                field.setLength(0);
            } else if (c == '\n') {
                fields.add(field.toString());
                field.setLength(0);
                records.add(fields);
                fields = new ArrayList<>();
            } else {
                field.append(c);
            }
        }
        return records;
    }

    private static String writeCsv(List<List<String>> records) {
        return records.stream()
                .map(record -> record.stream().map(MissingItemPropertyTest::quote).collect(Collectors.joining(",")))
                .collect(Collectors.joining("\n", "", "\n"));
    }

    private static String quote(String field) {
        boolean needsQuotes = field.chars().anyMatch(c -> c == ',' || c == '"' || c == '\r' || c == '\n');
        return needsQuotes ? '"' + field.replace("\"", "\"\"") + '"' : field;
    }

    // --------------------------------------------------------------- Shared

    private static void assertRejected(ProviderPayloadParser parser, String payload, ProviderId provider, long seed,
                                       String missingItem) {
        assertThatThrownBy(() -> parser.parse(payload))
                .as("seed=%d, missing=%s", seed, missingItem)
                .isInstanceOfSatisfying(ProviderParsingException.class, e -> {
                    assertThat(e.provider()).isEqualTo(provider);
                    assertThat(e.getMessage()).containsIgnoringCase(missingItem).contains(provider.name());
                });
    }
}
