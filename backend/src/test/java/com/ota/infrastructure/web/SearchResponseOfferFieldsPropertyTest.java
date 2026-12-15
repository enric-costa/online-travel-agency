package com.ota.infrastructure.web;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.ota.domain.AggregatedResult;
import com.ota.domain.FlightSegment;
import com.ota.domain.Markup;
import com.ota.domain.Money;
import com.ota.domain.PricedItinerary;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
class SearchResponseOfferFieldsPropertyTest {

    private static final int CASES = 150;
    private static final Set<String> OFFER_FIELDS = Set.of("provider", "offerId", "itineraryId", "price", "segments");
    private static final String[] AIRPORTS = {"MAD", "BCN", "LHR", "CDG", "JFK", "AMS"};

    @Autowired
    private JsonMapper jsonMapper;

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 6.2, 6.3, 6.4, 6.5, 6.6</b>
     */
    @DisplayName("Feature: 007_cheapest_itinerary_with_markup, Property 9: "
            + "The API maps each priced itinerary to one offer without exposing the margin")
    @ParameterizedTest(name = "Feature: 007_cheapest_itinerary_with_markup, Property 9: "
            + "The API maps each priced itinerary to one offer without exposing the margin [seed={0}]")
    @MethodSource("seeds")
    void theApiMapsEachPricedItineraryToOneOfferWithoutExposingTheMargin(long seed) {
        Random random = new Random(seed);
        BigDecimal percentage = BigDecimal.valueOf(random.nextInt(5_001), 2);
        List<PricedItinerary> itineraries = IntStream.range(0, random.nextInt(11))
                .mapToObj(i -> PricedItinerary.of(randomOffer(random, i), new Markup(percentage), new Money(BigDecimal.ZERO, "EUR")))
                .toList();

        JsonNode root = jsonMapper.readTree(jsonMapper.writeValueAsString(
                SearchResponse.from(new com.ota.domain.SearchPage(itineraries, List.of(), java.util.Optional.empty(), java.util.Optional.empty()), new CursorCodec("test-secret"))));

        JsonNode offers = root.get("offers");
        assertThat(offers.size()).as("offer count, seed %d", seed).isEqualTo(itineraries.size());
        IntStream.range(0, itineraries.size()).forEach(i -> {
            PricedItinerary itinerary = itineraries.get(i);
            ProviderOffer winner = itinerary.offer();
            JsonNode node = offers.get(i);

            assertThat(StreamSupport.stream(node.propertyNames().spliterator(), false).toList())
                    .as("field set of offer %d, seed %d", i, seed)
                    .containsExactlyInAnyOrderElementsOf(OFFER_FIELDS);
            assertThat(node.get("provider").asString()).isEqualTo(winner.provider().name());
            assertThat(node.get("offerId").asString()).isEqualTo(winner.offerId());
            assertThat(node.get("itineraryId").asString()).isEqualTo(itinerary.itineraryId());
            assertThat(new BigDecimal(node.get("price").get("amount").asString()))
                    .as("price of offer %d, seed %d", i, seed)
                    .isEqualByComparingTo(itinerary.finalPrice().amount());
            assertThat(node.get("price").get("currency").asString())
                    .isEqualTo(itinerary.finalPrice().currency());
            assertThat(node.get("segments").size()).isEqualTo(winner.segments().size());
            IntStream.range(0, winner.segments().size()).forEach(j -> {
                FlightSegment segment = winner.segments().get(j);
                JsonNode segmentNode = node.get("segments").get(j);
                assertThat(segmentNode.get("flightNumber").asString()).isEqualTo(segment.flightNumber());
                assertThat(Instant.parse(segmentNode.get("departure").asString())).isEqualTo(segment.departure());
            });
        });
    }

    private static ProviderOffer randomOffer(Random random, int index) {
        ProviderId provider = ProviderId.values()[random.nextInt(ProviderId.values().length)];
        List<FlightSegment> segments = IntStream.range(0, 1 + random.nextInt(3))
                .mapToObj(i -> segment(random))
                .toList();
        Money price = new Money(BigDecimal.valueOf(random.nextInt(2_000_000), 2), "EUR");
        return new ProviderOffer(provider, provider + "-" + index + "-" + random.nextInt(10_000), segments, price);
    }

    private static FlightSegment segment(Random random) {
        Instant departure = Instant.parse("2030-01-01T00:00:00Z").plusSeconds(random.nextInt(365 * 86_400));
        return new FlightSegment("IB", "Iberia", "IB" + (100 + random.nextInt(900)),
                AIRPORTS[random.nextInt(AIRPORTS.length)], AIRPORTS[random.nextInt(AIRPORTS.length)],
                departure, departure.plusSeconds(1_800 + random.nextInt(12 * 3_600)));
    }
}
