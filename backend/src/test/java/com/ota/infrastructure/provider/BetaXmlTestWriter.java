package com.ota.infrastructure.provider;

import com.ota.domain.FlightSegment;
import com.ota.domain.ProviderOffer;
import java.io.StringWriter;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.function.UnaryOperator;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;

/**
 * Test-only writer for the Beta wire format: {@code FlightSearchResponse/Results/Result/Journey/Slice/Flight}
 * with {@code yyyyMMdd'T'HHmm'Z'} times and the price in integer minor units. Independent of the production
 * parser.
 */
public final class BetaXmlTestWriter {

    private static final DateTimeFormatter COMPACT_UTC =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmm'Z'").withZone(ZoneOffset.UTC);

    private BetaXmlTestWriter() {
    }

    public static String write(List<ProviderOffer> offers) {
        return write(offers, UnaryOperator.identity(), null);
    }

    /**
     * @param codeRewrite applied to carrier and airport codes, e.g. to lower-case them
     * @param sliceShuffle when not null, the {@code Slice} elements of each offer are written in a random order
     *                     while keeping their {@code seq} attributes
     */
    public static String write(List<ProviderOffer> offers, UnaryOperator<String> codeRewrite, Random sliceShuffle) {
        StringWriter out = new StringWriter();
        try {
            XMLStreamWriter xml = XMLOutputFactory.newFactory().createXMLStreamWriter(out);
            xml.writeStartElement("FlightSearchResponse");
            if (offers.isEmpty()) {
                xml.writeEmptyElement("Results");
            } else {
                xml.writeStartElement("Results");
                for (ProviderOffer offer : offers) {
                    writeResult(xml, offer, codeRewrite, sliceShuffle);
                }
                xml.writeEndElement();
            }
            xml.writeEndElement();
            xml.flush();
            xml.close();
        } catch (XMLStreamException e) {
            throw new IllegalStateException("Could not write Beta XML", e);
        }
        return out.toString();
    }

    private static void writeResult(XMLStreamWriter xml, ProviderOffer offer, UnaryOperator<String> codeRewrite,
                                    Random sliceShuffle) throws XMLStreamException {
        xml.writeStartElement("Result");
        xml.writeAttribute("ref", offer.offerId());
        xml.writeStartElement("Fare");
        xml.writeEmptyElement("Total");
        xml.writeAttribute("currency", offer.price().currency());
        xml.writeAttribute("minor", offer.price().amount().movePointRight(2).toBigIntegerExact().toString());
        xml.writeEndElement();
        xml.writeStartElement("Journey");
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < offer.segments().size(); i++) {
            order.add(i);
        }
        if (sliceShuffle != null) {
            Collections.shuffle(order, sliceShuffle);
        }
        for (int index : order) {
            xml.writeStartElement("Slice");
            xml.writeAttribute("seq", Integer.toString(index + 1));
            writeFlight(xml, offer.segments().get(index), codeRewrite);
            xml.writeEndElement();
        }
        xml.writeEndElement();
        xml.writeEndElement();
    }

    private static void writeFlight(XMLStreamWriter xml, FlightSegment segment, UnaryOperator<String> codeRewrite)
            throws XMLStreamException {
        xml.writeStartElement("Flight");
        xml.writeStartElement("Airline");
        xml.writeAttribute("code", codeRewrite.apply(segment.carrierCode()));
        xml.writeCharacters(segment.carrierName());
        xml.writeEndElement();
        writeText(xml, "Number", segment.flightNumber().substring(segment.carrierCode().length()));
        xml.writeStartElement("Route");
        writeText(xml, "Origin", codeRewrite.apply(segment.origin()));
        writeText(xml, "Destination", codeRewrite.apply(segment.destination()));
        xml.writeEndElement();
        xml.writeStartElement("Times");
        writeText(xml, "Departure", compact(segment.departure()));
        writeText(xml, "Arrival", compact(segment.arrival()));
        xml.writeEndElement();
        xml.writeEndElement();
    }

    private static void writeText(XMLStreamWriter xml, String name, String value) throws XMLStreamException {
        xml.writeStartElement(name);
        xml.writeCharacters(value);
        xml.writeEndElement();
    }

    private static String compact(Instant instant) {
        return COMPACT_UTC.format(instant);
    }
}
