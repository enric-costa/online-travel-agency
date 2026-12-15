package com.ota.infrastructure.web;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.ota.domain.AggregatedResult;
import com.ota.domain.FlightSegment;
import com.ota.domain.Markup;
import com.ota.domain.Money;
import com.ota.domain.PricedItinerary;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ProviderOutcome;

class SearchResponseMappingPropertyTest {

    private static final int CASES = 150;
    private static final String[] AIRPORTS = {"MAD", "BCN", "LHR", "CDG", "JFK", "AMS"};
    private static final String[] CARRIERS = {"IB", "BA", "AF", "KL", "VY"};

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 2.2, 2.3, 2.4, 2.7, 2.8, 2.9</b>
     */
    @DisplayName("Feature: 004_basic_search_api, Property 2: The response mirrors the aggregated result")
    @ParameterizedTest(name = "Feature: 004_basic_search_api, Property 2: The response mirrors the aggregated result [seed={0}]")
    @MethodSource("seeds")
    void theResponseMirrorsTheAggregatedResult(long seed) {
        Random random = new Random(seed);
        AggregatedResult result = randomResult(random);

        SearchResponse response = SearchResponse.from(new com.ota.domain.SearchPage(result.itineraries(), result.outcomes(), java.util.Optional.empty(), java.util.Optional.empty()), new CursorCodec("test-secret"));

        assertThat(response.offers()).as("offer count, seed %d", seed).hasSameSizeAs(result.itineraries());
        IntStream.range(0, result.itineraries().size()).forEach(i -> {
            PricedItinerary itinerary = result.itineraries().get(i);
            ProviderOffer offer = itinerary.offer();
            OfferDto dto = response.offers().get(i);
            assertThat(dto.provider()).as("provider of offer %d, seed %d", i, seed).isEqualTo(offer.provider().name());
            assertThat(dto.offerId()).as("offerId of offer %d, seed %d", i, seed).isEqualTo(offer.offerId());
            assertThat(dto.price().amount()).as("amount of offer %d, seed %d", i, seed)
                    .isEqualTo(itinerary.finalPrice().amount());
            assertThat(dto.itineraryId()).as("itineraryId of offer %d, seed %d", i, seed)
                    .isEqualTo(itinerary.itineraryId());
            assertThat(dto.price().currency()).as("currency of offer %d, seed %d", i, seed)
                    .isEqualTo(itinerary.finalPrice().currency());
            assertThat(dto.segments()).as("segment count of offer %d, seed %d", i, seed)
                    .hasSameSizeAs(offer.segments());
            IntStream.range(0, offer.segments().size()).forEach(j -> {
                FlightSegment segment = offer.segments().get(j);
                SegmentDto segmentDto = dto.segments().get(j);
                assertThat(segmentDto)
                        .as("segment %d of offer %d, seed %d", j, i, seed)
                        .isEqualTo(new SegmentDto(
                                segment.carrierCode(), segment.carrierName(), segment.flightNumber(),
                                segment.origin(), segment.destination(), segment.departure(), segment.arrival()));
            });
        });

        assertThat(response.providers()).as("provider status count, seed %d", seed)
                .hasSameSizeAs(result.outcomes());
        IntStream.range(0, result.outcomes().size()).forEach(i -> {
            ProviderOutcome outcome = result.outcomes().get(i);
            assertThat(response.providers().get(i))
                    .as("status %d, seed %d", i, seed)
                    .isEqualTo(new ProviderStatusDto(
                            outcome.provider().name(), outcome.status().name(), outcome.elapsed().toMillis()));
        });
    }

    private static AggregatedResult randomResult(Random random) {
        List<PricedItinerary> offers = IntStream.range(0, random.nextInt(11))
                .mapToObj(i -> PricedItinerary.of(randomOffer(random, i), new Markup(new BigDecimal("7.5")), new Money(BigDecimal.ZERO, "EUR")))
                .toList();
        ProviderOutcome.Status[] statuses = ProviderOutcome.Status.values();
        List<ProviderOutcome> outcomes = IntStream.range(0, random.nextInt(ProviderId.values().length + 1))
                .mapToObj(i -> new ProviderOutcome(
                        pick(random, ProviderId.values()),
                        pick(random, statuses),
                        Duration.ofMillis(random.nextInt(10_000))))
                .toList();
        return new AggregatedResult(offers, outcomes);
    }

    private static ProviderOffer randomOffer(Random random, int index) {
        ProviderId provider = pick(random, ProviderId.values());
        List<FlightSegment> segments = IntStream.range(0, 1 + random.nextInt(4))
                .mapToObj(i -> randomSegment(random))
                .toList();
        Money price = new Money(BigDecimal.valueOf(random.nextInt(2_000_000), 2), "EUR");
        return new ProviderOffer(provider, provider + "-" + index + "-" + random.nextInt(10_000), segments, price);
    }

    private static FlightSegment randomSegment(Random random) {
        String carrier = pick(random, CARRIERS);
        Instant departure = Instant.parse("2030-01-01T00:00:00Z").plusSeconds(random.nextInt(365 * 86_400));
        return new FlightSegment(
                carrier, "Carrier " + carrier, carrier + (100 + random.nextInt(9_900)),
                pick(random, AIRPORTS), pick(random, AIRPORTS),
                departure, departure.plusSeconds(1_800 + random.nextInt(12 * 3_600)));
    }

    private static <T> T pick(Random random, T[] values) {
        return values[random.nextInt(values.length)];
    }
}
