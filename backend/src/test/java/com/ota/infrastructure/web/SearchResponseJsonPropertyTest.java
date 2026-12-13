package com.ota.infrastructure.web;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
class SearchResponseJsonPropertyTest {

    private static final int CASES = 150;
    private static final Pattern AMOUNT_TEXT = Pattern.compile("\"amount\":(-?[0-9.eE+-]+)");
    private static final Pattern DECIMAL_TEXT = Pattern.compile("\\d+\\.\\d{2}");

    @Autowired
    private JsonMapper jsonMapper;

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 2.5, 2.6</b>
     */
    @DisplayName("Feature: 004_basic_search_api, Property 3: Times and prices survive JSON rendering")
    @ParameterizedTest(name = "Feature: 004_basic_search_api, Property 3: Times and prices survive JSON rendering "
            + "[seed={0}]")
    @MethodSource("seeds")
    void timesAndPricesSurviveJsonRendering(long seed) {
        Random random = new Random(seed);
        List<OfferDto> offers = IntStream.range(0, 1 + random.nextInt(5))
                .mapToObj(i -> offer(random, i))
                .toList();

        String json = jsonMapper.writeValueAsString(new SearchResponse(offers, List.of(), new SearchResponse.PageInfo(offers.size(), null, null, false)));
        JsonNode root = jsonMapper.readTree(json);

        List<String> amountTexts = new ArrayList<>();
        Matcher matcher = AMOUNT_TEXT.matcher(json);
        while (matcher.find()) {
            amountTexts.add(matcher.group(1));
        }
        assertThat(amountTexts).as("amount texts for seed %d in %s", seed, json).hasSameSizeAs(offers);

        for (int i = 0; i < offers.size(); i++) {
            OfferDto offer = offers.get(i);
            JsonNode offerNode = root.get("offers").get(i);

            JsonNode amountNode = offerNode.get("price").get("amount");
            String text = amountTexts.get(i);
            assertThat(amountNode.isNumber()).as("amount is a JSON number, seed %d", seed).isTrue();
            assertThat(text).as("amount text, seed %d", seed)
                    .isEqualTo(offer.price().amount().toPlainString())
                    .matches(DECIMAL_TEXT);
            assertThat(new BigDecimal(text)).as("amount round trip, seed %d", seed)
                    .isEqualTo(offer.price().amount());

            for (int s = 0; s < offer.segments().size(); s++) {
                SegmentDto segment = offer.segments().get(s);
                JsonNode segmentNode = offerNode.get("segments").get(s);
                assertInstant(seed, segmentNode.get("departure"), segment.departure());
                assertInstant(seed, segmentNode.get("arrival"), segment.arrival());
            }
        }
    }

    private static void assertInstant(long seed, JsonNode node, Instant expected) {
        assertThat(node.isString()).as("instant is a JSON string, seed %d", seed).isTrue();
        String text = node.asString();
        assertThat(text).as("instant text, seed %d", seed).endsWith("Z");
        assertThat(Instant.parse(text)).as("instant round trip, seed %d", seed).isEqualTo(expected);
    }

    private static OfferDto offer(Random random, int index) {
        BigDecimal amount = switch (random.nextInt(5)) {
            case 0 -> new BigDecimal("0.00");
            case 1 -> BigDecimal.valueOf(random.nextInt(100_000)).setScale(2);
            case 2 -> BigDecimal.valueOf(Long.MAX_VALUE, 2);
            case 3 -> BigDecimal.valueOf(random.nextLong(Long.MAX_VALUE), 2);
            default -> BigDecimal.valueOf(random.nextInt(2_000_000), 2);
        };
        List<SegmentDto> segments = IntStream.range(0, 1 + random.nextInt(3))
                .mapToObj(s -> segment(random))
                .toList();
        return new OfferDto("ALPHA", "offer-" + index, "itinerary-" + index, new PriceDto(amount, "EUR"), segments);
    }

    private static SegmentDto segment(Random random) {
        // Mix whole-second and sub-second instants, across a wide date range.
        Instant departure = Instant.ofEpochSecond(random.nextLong(4_000_000_000L), random.nextInt(3) == 0
                ? random.nextInt(1_000_000_000) : 0);
        Instant arrival = departure.plusSeconds(1800 + random.nextInt(36_000));
        return new SegmentDto("IB", "Iberia", "IB" + (100 + random.nextInt(900)), "MAD", "LHR", departure, arrival);
    }
}
