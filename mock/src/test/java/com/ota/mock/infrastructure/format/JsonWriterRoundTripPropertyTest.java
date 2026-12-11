package com.ota.mock.infrastructure.format;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ota.mock.domain.Money;
import com.ota.mock.domain.ProviderId;
import com.ota.mock.domain.ProviderOffer;
import com.ota.mock.domain.Segment;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Property 8: parsing the JSON writer output with an independent reader yields the input offers. */
class JsonWriterRoundTripPropertyTest {

    private static final int CASES = 200;
    private static final JsonMapper READER = JsonMapper.builder().build();

    private static final List<String> HOSTILE_NAMES = List.of(
            "Air \"Quoted\" Lines", "Back\\slash Air", "Line\nBreak\r\nAir", "Tab\tAir",
            "</script><b>&amp;</b>", "Ünï-cödé Ängel Ðir", "航空公司", "Emoji \uD83D\uDE80 Air",
            "Ctrl\u0001\u001F Air", "Sep\u2028\u2029 Air", "{\"json\":[1,2]}", "a,b|c:d%e", "  padded  ", "");

    /** Edge-case seeds first, then a fixed pseudo-random sequence so runs are reproducible. */
    static Stream<Long> seeds() {
        SplittableRandom random = new SplittableRandom(20260108L);
        return Stream.concat(Stream.of(0L, 1L, -1L, 42L, Long.MAX_VALUE, Long.MIN_VALUE),
                LongStream.generate(random::nextLong).limit(CASES).boxed());
    }

    /**
     * Feature: 001_mock_provider_service, Property 8: JSON writer round trip
     * <p><b>Validates: Requirements 4.4, 4.5, 5.1, 5.3</b>
     */
    @ParameterizedTest(name = "Feature: 001_mock_provider_service, Property 8: JSON writer round trip [seed={0}]")
    @MethodSource("seeds")
    void jsonOutputRoundTrips(long seed) {
        List<ProviderOffer> offers = offers(new SplittableRandom(seed));
        String message = "seed=" + seed;

        String json = new JsonFlightWriter().write(offers);
        JsonNode root = READER.readTree(json);

        assertTrue(root.isArray(), message + ": root is not a JSON array: " + json);
        assertEquals(offers.size(), root.size(), message + ": offer count");
        if (offers.isEmpty()) {
            assertEquals("[]", json, message + ": empty payload");
        }
        IntStream.range(0, offers.size()).forEach(i -> assertOffer(offers.get(i), root.get(i), message + " offer#" + i));
    }

    private static void assertOffer(ProviderOffer expected, JsonNode node, String message) {
        assertEquals(expected.offerId(), node.get("id").asString(), message + ": id");
        JsonNode price = node.get("price");
        assertTrue(price.get("amount").isNumber(), message + ": price amount must be a JSON number");
        assertEquals(expected.price(), new Money(price.get("amount").decimalValue(), price.get("currency").asString()),
                message + ": price");
        JsonNode legs = node.get("legs");
        assertEquals(expected.segments().size(), legs.size(), message + ": leg count");
        IntStream.range(0, legs.size()).forEach(i -> {
            JsonNode leg = legs.get(i);
            Segment actual = new Segment(
                    leg.get("carrier").asString(), leg.get("carrierName").asString(), leg.get("flightNo").asString(),
                    leg.get("from").asString(), leg.get("to").asString(),
                    Instant.parse(leg.get("departs").asString()), Instant.parse(leg.get("arrives").asString()));
            assertEquals(expected.segments().get(i), actual, message + " leg#" + i);
        });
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
        Instant departure = Instant.ofEpochSecond(random.nextLong(0, 4_000_000_000L));
        Instant arrival = departure.plusSeconds(random.nextLong(60, 20 * 3600));
        return new Segment(carrier, HOSTILE_NAMES.get(random.nextInt(HOSTILE_NAMES.size())),
                carrier + random.nextInt(1, 10_000), code(random, 3), code(random, 3), departure, arrival);
    }

    private static String code(SplittableRandom random, int length) {
        return random.ints(length, 'A', 'Z' + 1)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
    }
}
