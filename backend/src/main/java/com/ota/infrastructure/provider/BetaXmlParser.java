package com.ota.infrastructure.provider;

import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

import com.ota.domain.FlightSegment;
import com.ota.domain.Money;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;

/**
 * Parses the Beta format: {@code FlightSearchResponse/Results/Result/Journey/Slice/Flight}, with times as
 * {@code yyyyMMdd'T'HHmm'Z'} (UTC) and the price as integer minor units in {@code Fare/Total/@minor}.
 *
 * <p>The StAX reader never resolves DTDs or external entities, so a hostile payload cannot read local files or
 * reach the network; it fails as a parsing error instead.
 */
public final class BetaXmlParser implements ProviderPayloadParser {

    private static final String ROOT = "FlightSearchResponse";
    private static final String RESULT_PATH = ROOT + "/Results/Result";
    private static final String SLICE_PATH = RESULT_PATH + "/Journey/Slice";
    private static final String FLIGHT_PATH = SLICE_PATH + "/Flight";
    private static final DateTimeFormatter COMPACT_UTC = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmm'Z'");

    private final ParsingSupport support = new ParsingSupport(ProviderId.BETA);
    private final XMLInputFactory factory = newSecureFactory();

    @Override
    public ProviderId providerId() {
        return ProviderId.BETA;
    }

    /** Reads the StAX events over the stream and emits each offer at its closing {@code Result} element. */
    @Override
    public void parse(InputStream body, Consumer<ProviderOffer> sink) {
        PushbackInputStream input = new PushbackInputStream(body);
        skipBlank(input);
        XMLStreamReader reader = null;
        try {
            reader = factory.createXMLStreamReader(input);
            read(reader, sink);
        } catch (XMLStreamException e) {
            throw support.malformed(null, "ill-formed XML", e);
        } finally {
            close(reader);
        }
    }

    /** Leaves the stream at its first non-whitespace byte, or fails when there is none. */
    private void skipBlank(PushbackInputStream input) {
        try {
            int b;
            do {
                b = input.read();
            } while (b == ' ' || b == '\t' || b == '\r' || b == '\n');
            if (b < 0) {
                throw support.malformed(null, "empty payload", null);
            }
            input.unread(b);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void read(XMLStreamReader reader, Consumer<ProviderOffer> sink) throws XMLStreamException {
        Deque<String> path = new ArrayDeque<>();
        StringBuilder text = new StringBuilder();
        boolean rootSeen = false;
        boolean resultsSeen = false;
        ResultState result = null;
        SliceState slice = null;

        while (reader.hasNext()) {
            int event = reader.next();
            switch (event) {
                case XMLStreamConstants.DTD ->
                        throw support.malformed(null, "DTD declarations are not allowed", null);
                case XMLStreamConstants.START_ELEMENT -> {
                    String name = reader.getLocalName();
                    if (path.isEmpty()) {
                        if (rootSeen || !ROOT.equals(name)) {
                            throw support.malformed(name, "unexpected root element '" + name + "', expected " + ROOT,
                                    null);
                        }
                        rootSeen = true;
                    }
                    path.addLast(name);
                    String current = joined(path);
                    text.setLength(0);
                    switch (current) {
                        case ROOT + "/Results" -> resultsSeen = true;
                        case RESULT_PATH -> {
                            String ref = support.require(reader.getAttributeValue(null, "ref"), current, "@ref");
                            result = new ResultState(ref);
                        }
                        case RESULT_PATH + "/Fare/Total" -> readTotal(reader, result, current);
                        case SLICE_PATH -> slice = new SliceState(reader.getAttributeValue(null, "seq"), current);
                        case FLIGHT_PATH + "/Airline" ->
                                slice.carrierCode = reader.getAttributeValue(null, "code");
                        default -> { }
                    }
                }
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA, XMLStreamConstants.SPACE ->
                        text.append(reader.getText());
                case XMLStreamConstants.END_ELEMENT -> {
                    String current = joined(path);
                    String value = text.toString().trim();
                    switch (current) {
                        case RESULT_PATH -> {
                            sink.accept(result.toOffer(support));
                            result = null;
                        }
                        case SLICE_PATH -> {
                            result.addSlice(slice, support);
                            slice = null;
                        }
                        case FLIGHT_PATH + "/Airline" -> slice.carrierName = value;
                        case FLIGHT_PATH + "/Number" -> slice.number = value;
                        case FLIGHT_PATH + "/Route/Origin" -> slice.origin = value;
                        case FLIGHT_PATH + "/Route/Destination" -> slice.destination = value;
                        case FLIGHT_PATH + "/Times/Departure" -> slice.departure = value;
                        case FLIGHT_PATH + "/Times/Arrival" -> slice.arrival = value;
                        default -> { }
                    }
                    path.removeLast();
                    text.setLength(0);
                }
                default -> { }
            }
        }
        if (!rootSeen) {
            throw support.malformed(null, "no root element", null);
        }
        if (!resultsSeen) {
            throw support.missing(ROOT, "Results");
        }
    }

    private void readTotal(XMLStreamReader reader, ResultState result, String path) {
        String location = path + "[ref=" + result.ref + "]";
        result.currency = support.require(reader.getAttributeValue(null, "currency"), location, "@currency");
        String minor = support.require(reader.getAttributeValue(null, "minor"), location, "@minor");
        result.total = support.convert(location, "@minor", minor,
                () -> BigDecimal.valueOf(Long.parseLong(minor.trim()), 2));
    }

    private static String joined(Deque<String> path) {
        return String.join("/", path);
    }

    private static XMLInputFactory newSecureFactory() {
        XMLInputFactory f = XMLInputFactory.newFactory();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        f.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, false);
        return f;
    }

    private static void close(XMLStreamReader reader) {
        if (reader != null) {
            try {
                reader.close();
            } catch (XMLStreamException ignored) {
                // Nothing useful to do when closing an in-memory reader fails.
            }
        }
    }

    /** Collects one {@code Result} until its closing tag. */
    private static final class ResultState {
        private final String ref;
        private String currency;
        private BigDecimal total;
        private final Map<Integer, FlightSegment> segmentsBySeq = new TreeMap<>();

        ResultState(String ref) {
            this.ref = ref;
        }

        void addSlice(SliceState slice, ParsingSupport support) {
            String location = slice.location + "[ref=" + ref + "]";
            String seqText = support.require(slice.seq, location, "@seq");
            int seq = support.convert(location, "@seq", seqText, () -> Integer.parseInt(seqText.trim()));
            if (segmentsBySeq.containsKey(seq)) {
                throw support.invalid(location, "@seq", seqText, new IllegalArgumentException("duplicate seq"));
            }
            segmentsBySeq.put(seq, slice.toSegment(location, support));
        }

        ProviderOffer toOffer(ParsingSupport support) {
            String location = RESULT_PATH + "[ref=" + ref + "]";
            support.require(currency, location, "Fare/Total");
            support.require(total, location, "Fare/Total/@minor");
            return support.build(location, () -> new ProviderOffer(ProviderId.BETA, ref,
                    List.copyOf(segmentsBySeq.values()), new Money(total, currency)));
        }
    }

    /** Collects one {@code Slice}/{@code Flight}. */
    private static final class SliceState {
        private final String seq;
        private final String location;
        private String carrierCode;
        private String carrierName;
        private String number;
        private String origin;
        private String destination;
        private String departure;
        private String arrival;

        SliceState(String seq, String location) {
            this.seq = seq;
            this.location = location;
        }

        FlightSegment toSegment(String where, ParsingSupport support) {
            String code = support.require(carrierCode, where, "Airline/@code");
            String name = support.require(carrierName, where, "Airline");
            String num = support.require(number, where, "Number");
            String from = support.require(origin, where, "Route/Origin");
            String to = support.require(destination, where, "Route/Destination");
            Instant departs = instant(support, where, "Times/Departure", departure);
            Instant arrives = instant(support, where, "Times/Arrival", arrival);
            return support.build(where,
                    () -> new FlightSegment(code, name, code.trim().toUpperCase(Locale.ROOT) + num, from, to, departs, arrives));
        }

        private static Instant instant(ParsingSupport support, String where, String field, String raw) {
            String value = support.require(raw, where, field);
            return support.convert(where, field, value,
                    () -> LocalDateTime.parse(value, COMPACT_UTC).toInstant(ZoneOffset.UTC));
        }
    }
}
