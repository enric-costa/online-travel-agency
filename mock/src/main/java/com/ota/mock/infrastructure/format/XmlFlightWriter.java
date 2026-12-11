package com.ota.mock.infrastructure.format;

import com.ota.mock.domain.ProviderOffer;
import com.ota.mock.domain.Segment;
import java.io.StringWriter;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;

/**
 * Beta format: nested XML with compact UTC date-times ({@code yyyyMMdd'T'HHmm'Z'}) and the price in integer minor
 * units. Each segment is at {@code FlightSearchResponse/Results/Result/Journey/Slice/Flight}. An empty list is
 * written as {@code <FlightSearchResponse><Results/></FlightSearchResponse>}. Text and attribute values are
 * escaped by the StAX writer.
 */
public final class XmlFlightWriter implements FlightFormatWriter {

    private static final DateTimeFormatter COMPACT_UTC =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmm'Z'").withZone(ZoneOffset.UTC);

    private final XMLOutputFactory factory = XMLOutputFactory.newFactory();

    @Override
    public String contentType() {
        return "application/xml";
    }

    @Override
    public String write(List<ProviderOffer> offers) {
        StringWriter out = new StringWriter();
        try {
            XMLStreamWriter xml = factory.createXMLStreamWriter(out);
            xml.writeStartElement("FlightSearchResponse");
            if (offers.isEmpty()) {
                xml.writeEmptyElement("Results");
            } else {
                xml.writeStartElement("Results");
                for (ProviderOffer offer : offers) {
                    writeResult(xml, offer);
                }
                xml.writeEndElement();
            }
            xml.writeEndElement();
            xml.flush();
            xml.close();
        } catch (XMLStreamException e) {
            throw new IllegalStateException("Could not write XML flight response", e);
        }
        return out.toString();
    }

    private void writeResult(XMLStreamWriter xml, ProviderOffer offer) throws XMLStreamException {
        xml.writeStartElement("Result");
        xml.writeAttribute("ref", offer.offerId());
        xml.writeStartElement("Fare");
        xml.writeEmptyElement("Total");
        xml.writeAttribute("currency", offer.price().currency());
        xml.writeAttribute("minor", offer.price().amount().movePointRight(2).toBigIntegerExact().toString());
        xml.writeEndElement();
        xml.writeStartElement("Journey");
        int seq = 1;
        for (Segment segment : offer.segments()) {
            xml.writeStartElement("Slice");
            xml.writeAttribute("seq", Integer.toString(seq++));
            writeFlight(xml, segment);
            xml.writeEndElement();
        }
        xml.writeEndElement();
        xml.writeEndElement();
    }

    private void writeFlight(XMLStreamWriter xml, Segment segment) throws XMLStreamException {
        xml.writeStartElement("Flight");
        xml.writeStartElement("Airline");
        xml.writeAttribute("code", segment.carrierCode());
        xml.writeCharacters(segment.carrierName());
        xml.writeEndElement();
        writeText(xml, "Number", numberWithoutCarrier(segment));
        xml.writeStartElement("Route");
        writeText(xml, "Origin", segment.origin());
        writeText(xml, "Destination", segment.destination());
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

    private static String numberWithoutCarrier(Segment segment) {
        String number = segment.flightNumber();
        return number.startsWith(segment.carrierCode())
                ? number.substring(segment.carrierCode().length())
                : number;
    }

    private static String compact(Instant instant) {
        return COMPACT_UTC.format(instant);
    }
}
