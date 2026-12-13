package com.ota.integration;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Test-only provider that streams a generated catalogue of an exact size for any searched route and date, in
 * the wire format of one provider. It exists because the Mock returns only the itineraries of the searched
 * route and date, about 6k per provider at 1,000,000 per day, so the Mock cannot put 1,000,000 offers on one
 * Miss_Path without a new Mock variable (spec 016, requirement 1.3).
 *
 * <p>Itinerary {@code i} is one direct flight whose carrier, flight number and times depend only on {@code i},
 * so the three providers describe the same itinerary when they offer the same {@code i}. The provider offers
 * the itineraries {@code [first, first + count)} and prices each one from {@code i} and the provider, so the
 * cheapest offer per itinerary and the size of the union are known without running the Backend.
 *
 * <p>The body is written through a small buffer, never built as a whole, so the generator needs almost no heap.
 */
public final class GeneratedProviderServer implements AutoCloseable {

    /** The wire format of each provider. */
    public enum Format { JSON, XML, CSV }

    private static final String[] CARRIER_CODES = {"IB", "VY", "BA", "LH", "AF", "KL", "FR", "U2"};
    private static final String[] CARRIER_NAMES =
            {"Iberia", "Vueling", "British Airways", "Lufthansa", "Air France", "KLM", "Ryanair", "easyJet"};
    private static final Instant FIRST_DEPARTURE = Instant.parse("2026-12-12T05:00:00Z");
    private static final DateTimeFormatter COMPACT_UTC =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmm'Z'").withZone(ZoneOffset.UTC);
    private static final int BUFFER_CHARS = 64 * 1024;

    private final HttpServer server;
    private final Format format;
    private final String providerName;
    private final int providerIndex;
    private final long first;
    private final long count;
    private final AtomicInteger calls = new AtomicInteger();

    private GeneratedProviderServer(Format format, String providerName, int providerIndex, long first, long count)
            throws IOException {
        this.format = format;
        this.providerName = providerName;
        this.providerIndex = providerIndex;
        this.first = first;
        this.count = count;
        this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/itineraries", this::handle);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
    }

    /** Starts a provider that offers the itineraries {@code first} to {@code first + count - 1}. */
    public static GeneratedProviderServer start(Format format, String providerName, int providerIndex,
            long first, long count) {
        try {
            return new GeneratedProviderServer(format, providerName, providerIndex, first, count);
        } catch (IOException e) {
            throw new IllegalStateException("could not start the generated provider " + providerName, e);
        }
    }

    public String baseUrl() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    public int calls() {
        return calls.get();
    }

    @Override
    public void close() {
        server.stop(0);
    }

    /** The base price in cents that {@code providerIndex} asks for itinerary {@code i}, from 30.00 to 400.00. */
    public static long priceCents(int providerIndex, long i) {
        return 3000 + Math.floorMod(i * 31 + providerIndex * 7919L + (i / 7) * 13, 37001L);
    }

    private void handle(HttpExchange exchange) throws IOException {
        calls.incrementAndGet();
        exchange.getResponseHeaders().add("Content-Type", switch (format) {
            case JSON -> "application/json";
            case XML -> "application/xml";
            case CSV -> "text/csv";
        });
        exchange.sendResponseHeaders(200, 0);
        try (OutputStream body = exchange.getResponseBody();
                Writer out = new BufferedWriter(new OutputStreamWriter(body, StandardCharsets.UTF_8), BUFFER_CHARS)) {
            switch (format) {
                case JSON -> writeJson(out);
                case XML -> writeXml(out);
                case CSV -> writeCsv(out);
            }
        } catch (IOException e) {
            // The Backend closed the connection (a cancelled or failed call). Nothing to do.
        } finally {
            exchange.close();
        }
    }

    private void writeJson(Writer out) throws IOException {
        out.write('[');
        for (long i = first; i < first + count; i++) {
            Flight f = new Flight(i);
            if (i > first) {
                out.write(',');
            }
            long cents = priceCents(providerIndex, i);
            out.write("{\"id\":\"" + providerName + "-" + i + "\",\"price\":{\"amount\":" + amount(cents)
                    + ",\"currency\":\"EUR\"},\"legs\":[{\"carrier\":\"" + f.code + "\",\"carrierName\":\"" + f.name
                    + "\",\"flightNo\":\"" + f.number + "\",\"from\":\"LHR\",\"to\":\"MAD\",\"departs\":\""
                    + f.departure + "\",\"arrives\":\"" + f.arrival + "\"}]}");
        }
        out.write(']');
    }

    private void writeXml(Writer out) throws IOException {
        out.write("<FlightSearchResponse><Results>");
        for (long i = first; i < first + count; i++) {
            Flight f = new Flight(i);
            out.write("<Result ref=\"" + providerName + "-" + i + "\"><Fare><Total currency=\"EUR\" minor=\""
                    + priceCents(providerIndex, i) + "\"/></Fare><Journey><Slice seq=\"1\"><Flight><Airline code=\""
                    + f.code + "\">" + f.name + "</Airline><Number>" + f.digits + "</Number><Route><Origin>LHR</Origin>"
                    + "<Destination>MAD</Destination></Route><Times><Departure>" + COMPACT_UTC.format(f.departure)
                    + "</Departure><Arrival>" + COMPACT_UTC.format(f.arrival)
                    + "</Arrival></Times></Flight></Slice></Journey></Result>");
        }
        out.write("</Results></FlightSearchResponse>");
    }

    private void writeCsv(Writer out) throws IOException {
        out.write("ref,total,ccy,segments\n");
        for (long i = first; i < first + count; i++) {
            Flight f = new Flight(i);
            out.write(providerName + "-" + i + "," + amount(priceCents(providerIndex, i)) + ",EUR," + f.number + ":"
                    + f.name.replace(" ", "%20") + ":LHR:MAD:" + f.departure.getEpochSecond() + ":"
                    + f.arrival.getEpochSecond() + "\n");
        }
    }

    private static String amount(long cents) {
        return (cents / 100) + "." + String.format("%02d", cents % 100);
    }

    /** The single flight of itinerary {@code i}. */
    private static final class Flight {
        final String code;
        final String name;
        final String digits;
        final String number;
        final Instant departure;
        final Instant arrival;

        Flight(long i) {
            int carrier = (int) (i % CARRIER_CODES.length);
            this.code = CARRIER_CODES[carrier];
            this.name = CARRIER_NAMES[carrier];
            this.digits = Long.toString(1000 + i);
            this.number = code + digits;
            this.departure = FIRST_DEPARTURE.plusSeconds(300L * (i % 204));
            this.arrival = departure.plusSeconds(60L * (60 + 5 * (i % 73)));
        }
    }
}
