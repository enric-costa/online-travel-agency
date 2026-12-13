package com.ota.infrastructure.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ota.domain.AggregatedResult;
import com.ota.domain.FakeFlightProvider;
import com.ota.domain.FlightProvider;
import com.ota.domain.FlightSearch;
import com.ota.domain.Markup;
import com.ota.domain.PricedItinerary;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ProviderOutcome;
import com.ota.domain.ProviderParsingException;
import com.ota.domain.ReadySetRef;
import com.ota.domain.ResultSetWriter;
import com.ota.domain.SearchFlights;
import com.ota.domain.StoredOfferIntake;
import com.ota.domain.TestValidators;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.LongStream;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Property 2: a valid payload with one defect injected into one offer, at a random position, makes the
 * Provider call fail with {@link ProviderParsingException}. Its intake receives {@code discard()} and never
 * {@code commit()}, and the aggregated result holds no offer from that Provider. The other Providers are
 * healthy, so the search still answers with their offers.
 *
 * <p>The malformed Provider is a real {@link HttpFlightProvider} reading from a stub HTTP server, so the
 * streaming read, the parser and the engine are all in the path.
 */
class MalformedPayloadLeavesNoOffersPropertyTest {

    private static final int CASES = 150;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final FlightSearch SEARCH = new FlightSearch("BCN", "LHR", LocalDate.of(2026, 1, 3));

    private HttpServer server;
    private volatile String body = "";
    private volatile String contentType = "text/plain";

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    @BeforeEach
    void startStub() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", contentType);
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopStub() {
        server.stop(0);
    }

    /**
     * <b>Validates: Requirements 4.3</b>
     */
    @DisplayName("Feature: 016_performance_tuning_and_validation, Property 2: A malformed payload leaves no offers from its Provider")
    @ParameterizedTest(name = "Feature: 016_performance_tuning_and_validation, Property 2: A malformed payload leaves no offers from its Provider [seed={0}]")
    @MethodSource("seeds")
    void malformedPayloadLeavesNoOffersFromItsProvider(long seed) throws Exception {
        Random random = new Random(seed);
        ProviderId broken = ProviderId.values()[(int) (seed % ProviderId.values().length)];
        // At least two offers, so the defect often sits after offers that were already delivered.
        List<ProviderOffer> offers = new OfferGenerator(seed).offers(broken, 2, 8);
        body = inject(broken, offers, random);
        contentType = switch (broken) {
            case ALPHA -> "application/json";
            case BETA -> "application/xml";
            case GAMMA -> "text/csv";
        };
        HttpFlightProvider malformed = new HttpFlightProvider(parserFor(broken),
                ProvidersConfiguration.api("http://localhost:" + server.getAddress().getPort(), Duration.ofSeconds(5)));

        // The Provider call itself fails with a parsing error.
        assertThatThrownBy(() -> malformed.stream(SEARCH, offer -> { }))
                .as("seed=%d, provider=%s", seed, broken)
                .isInstanceOfSatisfying(ProviderParsingException.class,
                        e -> assertThat(e.provider()).isEqualTo(broken));

        List<FlightProvider> providers = providers(broken, malformed, seed);
        List<ProviderOffer> healthyOffers = providers.stream()
                .filter(p -> p.id() != broken)
                .flatMap(p -> p.search(SEARCH).stream())
                .toList();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            SearchFlights engine = new SearchFlights(providers, executor, Duration.ofSeconds(10),
                    new Markup(BigDecimal.ZERO), TestValidators.acceptAll());

            // Through the store path: the recording intake sees discard() and never commit().
            RecordingWriter writer = new RecordingWriter();
            List<ProviderOutcome> outcomes = engine.searchInto(SEARCH, writer);

            assertThat(outcomes).as("seed=%d", seed).filteredOn(o -> o.provider() == broken)
                    .singleElement().extracting(ProviderOutcome::status).isEqualTo(ProviderOutcome.Status.FAILED);
            RecordingIntake intake = writer.intakes.get(broken);
            assertThat(intake.discards).as("discards, seed=%d", seed).hasValue(1);
            assertThat(intake.commits).as("commits, seed=%d", seed).hasValue(0);
            assertThat(writer.intakes.entrySet().stream()
                    .filter(e -> e.getKey() != broken)
                    .allMatch(e -> e.getValue().commits.get() == 1 && e.getValue().discards.get() == 0))
                    .as("healthy providers committed, seed=%d", seed).isTrue();

            // Through the in-memory path: no offer from the malformed Provider in the result.
            AggregatedResult result = engine.search(SEARCH);
            assertThat(result.itineraries()).as("seed=%d", seed)
                    .extracting(PricedItinerary::offer)
                    .noneMatch(offer -> offer.provider() == broken)
                    .containsExactlyInAnyOrderElementsOf(
                            com.ota.domain.CheapestOffers.select(healthyOffers));
        }
    }

    private static List<FlightProvider> providers(ProviderId broken, HttpFlightProvider malformed, long seed) {
        List<FlightProvider> providers = new ArrayList<>();
        OfferGenerator generator = new OfferGenerator(seed + 1_000_000);
        for (ProviderId id : ProviderId.values()) {
            providers.add(id == broken ? malformed : FakeFlightProvider.returning(id, generator.offers(id, 1, 4)));
        }
        return providers;
    }

    private static ProviderPayloadParser parserFor(ProviderId id) {
        return switch (id) {
            case ALPHA -> new AlphaJsonParser();
            case BETA -> new BetaXmlParser();
            case GAMMA -> new GammaCsvParser();
        };
    }

    // --------------------------------------------------------------- Defect injection

    private static String inject(ProviderId id, List<ProviderOffer> offers, Random random) throws Exception {
        return switch (id) {
            case ALPHA -> injectAlpha(offers, random);
            case BETA -> injectBeta(offers, random);
            case GAMMA -> injectGamma(offers, random);
        };
    }

    private static final List<String> ALPHA_REQUIRED = List.of("id", "price", "legs");

    private static String injectAlpha(List<ProviderOffer> offers, Random random) {
        ArrayNode root = (ArrayNode) JSON.readTree(AlphaJsonTestWriter.write(offers));
        ObjectNode offer = (ObjectNode) root.get(random.nextInt(root.size()));
        String key = ALPHA_REQUIRED.get(random.nextInt(ALPHA_REQUIRED.size()));
        assertThat(offer.remove(key)).as("removed %s", key).isNotNull();
        return JSON.writeValueAsString((JsonNode) root);
    }

    private static String injectBeta(List<ProviderOffer> offers, Random random) throws Exception {
        Document document = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new InputSource(new StringReader(BetaXmlTestWriter.write(offers))));
        var results = document.getElementsByTagName("Result");
        Element result = (Element) results.item(random.nextInt(results.getLength()));
        // Either the whole price block or the flight number of one slice.
        Element target = random.nextBoolean()
                ? (Element) result.getElementsByTagName("Fare").item(0)
                : (Element) result.getElementsByTagName("Number").item(0);
        target.getParentNode().removeChild(target);
        var transformer = TransformerFactory.newInstance().newTransformer();
        transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
        StringWriter out = new StringWriter();
        transformer.transform(new DOMSource(document), new StreamResult(out));
        return out.toString();
    }

    /**
     * The writer escapes line breaks inside parts, so each record is one line: replace a random record by
     * one with a price that is not a number, or one with a missing field.
     */
    private static String injectGamma(List<ProviderOffer> offers, Random random) {
        String[] lines = GammaCsvTestWriter.write(offers).split("\n", -1);
        int record = 1 + random.nextInt(offers.size());
        lines[record] = random.nextBoolean()
                ? "bad-ref,not-a-number,EUR,IB1:Iberia:BCN:LHR:0:60"
                : "bad-ref,10.00,EUR";
        return String.join("\n", Arrays.asList(lines));
    }

    // --------------------------------------------------------------- Recording intake

    private static final class RecordingIntake implements StoredOfferIntake {
        final java.util.concurrent.atomic.AtomicInteger commits = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger discards = new java.util.concurrent.atomic.AtomicInteger();
        final List<PricedItinerary> accepted = new CopyOnWriteArrayList<>();

        @Override
        public void accept(PricedItinerary offer) {
            accepted.add(offer);
        }

        @Override
        public void commit() {
            commits.incrementAndGet();
        }

        @Override
        public void discard() {
            discards.incrementAndGet();
        }
    }

    private static final class RecordingWriter implements ResultSetWriter {
        final Map<ProviderId, RecordingIntake> intakes = new ConcurrentHashMap<>();

        @Override
        public StoredOfferIntake open(ProviderId provider) {
            RecordingIntake intake = new RecordingIntake();
            intakes.put(provider, intake);
            return intake;
        }

        @Override
        public ReadySetRef complete(List<ProviderOutcome> outcomes, Instant createdAt, Instant expiresAt) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void abort() {
            throw new UnsupportedOperationException();
        }
    }
}
