package com.ota.mock.infrastructure.format;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ota.mock.domain.Money;
import com.ota.mock.domain.ProviderId;
import com.ota.mock.domain.ProviderOffer;
import com.ota.mock.domain.Segment;
import java.io.StringReader;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Example tests for the three Empty Payloads and for the differing field names, date-time and price notations
 * of the Alpha (JSON), Beta (XML) and Gamma (CSV) writers.
 *
 * <p><b>Validates: Requirements 5.3, 5.4, 6.4, 6.6, 7.4, 7.6</b>
 */
class FormatWritersExampleTest {

    private static final Instant DEPARTURE = Instant.parse("2026-03-15T08:30:00Z");
    private static final Instant ARRIVAL = Instant.parse("2026-03-15T10:05:00Z");

    private static final List<ProviderOffer> ONE_OFFER = List.of(new ProviderOffer(
            ProviderId.ALPHA, "OFFER-1",
            List.of(new Segment("IB", "Iberia", "IB3201", "MAD", "LHR", DEPARTURE, ARRIVAL)),
            new Money(new BigDecimal("123.5"), "EUR")));

    // --- Empty Payloads ---

    @Test
    void jsonEmptyPayloadIsEmptyArray() {
        assertEquals("[]", new JsonFlightWriter().write(List.of()));
    }

    @Test
    void xmlEmptyPayloadIsRootWithEmptyResults() throws Exception {
        String xml = new XmlFlightWriter().write(List.of());

        assertEquals("<FlightSearchResponse><Results/></FlightSearchResponse>", xml);
        Element root = parse(xml).getDocumentElement();
        assertEquals("FlightSearchResponse", root.getTagName());
        assertEquals(0, root.getElementsByTagName("Result").getLength());
    }

    @Test
    void csvEmptyPayloadIsHeaderLineOnly() {
        String csv = new CsvFlightWriter().write(List.of());

        assertEquals("ref,total,ccy,segments", csv.strip());
        assertEquals(1, csv.lines().count());
    }

    // --- Differing field names, date-time and price notations ---

    @Test
    void jsonUsesIsoInstantsAndNumericPrice() {
        JsonNode offer = JsonMapper.builder().build().readTree(new JsonFlightWriter().write(ONE_OFFER)).get(0);
        JsonNode leg = offer.get("legs").get(0);

        assertEquals("2026-03-15T08:30:00Z", leg.get("departs").asString());
        assertEquals("2026-03-15T10:05:00Z", leg.get("arrives").asString());
        assertTrue(offer.get("price").get("amount").isNumber());
        assertEquals(0, new BigDecimal("123.50").compareTo(offer.get("price").get("amount").decimalValue()));
        assertEquals("EUR", offer.get("price").get("currency").asString());
        assertEquals("MAD", leg.get("from").asString());
    }

    @Test
    void xmlUsesCompactDateTimesAndMinorUnitPrice() throws Exception {
        Document doc = parse(new XmlFlightWriter().write(ONE_OFFER));

        assertEquals("20260315T0830Z", text(doc, "Departure"));
        assertEquals("20260315T1005Z", text(doc, "Arrival"));
        Element total = (Element) doc.getElementsByTagName("Total").item(0);
        assertEquals("12350", total.getAttribute("minor"));
        assertEquals("EUR", total.getAttribute("currency"));
        assertEquals("MAD", text(doc, "Origin"));
    }

    @Test
    void csvUsesEpochSecondsAndDecimalStringPrice() {
        String[] lines = new CsvFlightWriter().write(ONE_OFFER).split("\n");

        assertEquals(2, lines.length);
        String expectedSegment = "IB3201:Iberia:MAD:LHR:" + DEPARTURE.getEpochSecond() + ":" + ARRIVAL.getEpochSecond();
        assertEquals("OFFER-1,123.50,EUR," + expectedSegment, lines[1]);
    }

    @Test
    void writersUseDistinctFieldNamesAndDateTimeNotations() {
        String json = new JsonFlightWriter().write(ONE_OFFER);
        String xml = new XmlFlightWriter().write(ONE_OFFER);
        String csv = new CsvFlightWriter().write(ONE_OFFER);

        // Field names differ: each payload carries its own vocabulary only.
        assertTrue(json.contains("\"departs\"") && json.contains("\"legs\""));
        assertTrue(xml.contains("<Departure>") && xml.contains("<Journey>"));
        assertTrue(csv.startsWith("ref,total,ccy,segments"));
        assertFalse(xml.contains("departs") || csv.contains("departs"));
        assertFalse(json.contains("Departure") || csv.contains("Departure"));
        assertFalse(json.contains("segments") || xml.contains("segments"));

        // Date-time notations differ: ISO-8601 instant, compact UTC, epoch seconds.
        assertTrue(json.contains("2026-03-15T08:30:00Z"));
        assertFalse(xml.contains("2026-03-15T08:30:00Z") || csv.contains("2026-03-15T08:30:00Z"));
        assertTrue(xml.contains("20260315T0830Z"));
        assertFalse(json.contains("20260315T0830Z") || csv.contains("20260315T0830Z"));
        assertTrue(csv.contains(Long.toString(DEPARTURE.getEpochSecond())));
        assertFalse(json.contains(Long.toString(DEPARTURE.getEpochSecond()))
                || xml.contains(Long.toString(DEPARTURE.getEpochSecond())));

        // Price notations differ: JSON number, XML integer minor units, CSV quoted-free decimal string.
        assertTrue(json.contains("123.5"));
        assertTrue(xml.contains("minor=\"12350\""));
        assertTrue(csv.contains(",123.50,"));
        assertFalse(xml.contains("123.5"));
    }

    private static Document parse(String xml) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
    }

    private static String text(Document doc, String tag) {
        return doc.getElementsByTagName(tag).item(0).getTextContent();
    }
}
