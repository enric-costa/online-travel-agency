package com.ota.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Properties 2, 4 and 5 of spec 012: expiry by completeness, outcome classification and bounded order. */
class CachedResultsPropertyTest {

    private static final int CASES = 200;
    private static final SearchKey KEY = new SearchKey(LocalDate.of(2030, 1, 1), "MAD", "BCN");

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 4.1</b>
     */
    @DisplayName("Feature: 012_cached_search_results, Property 2: Expiry follows completeness")
    @ParameterizedTest(name = "Feature: 012_cached_search_results, Property 2: Expiry follows completeness "
            + "[seed={0}]")
    @MethodSource("seeds")
    void expiryFollowsCompleteness(long seed) {
        Random random = new Random(seed);
        Instant createdAt = Instant.ofEpochSecond(random.nextInt(2_000_000_000), random.nextInt(1_000_000_000));
        Duration complete = Duration.ofMillis(1 + random.nextInt(86_400_000));
        Duration partial = Duration.ofMillis(1 + random.nextInt(86_400_000));
        ResultTtl ttl = new ResultTtl(complete, partial);
        boolean partialSet = random.nextBoolean();

        assertThat(ttl.expiresAt(createdAt, partialSet))
                .as("expiry for seed %d (partial=%s)", seed, partialSet)
                .isEqualTo(createdAt.plus(partialSet ? partial : complete));

        // The same rule holds when the set is built from an aggregation: its completeness picks the TTL.
        List<ProviderOutcome> outcomes = randomOutcomes(random, true);
        ResultSet set = ResultSet.of(KEY, new AggregatedResult(List.of(), outcomes), createdAt, ttl);
        assertThat(set.expiresAt())
                .as("set expiry for outcomes %s (seed %d)", outcomes, seed)
                .isEqualTo(createdAt.plus(set.isPartial() ? partial : complete));
        assertThat(set.createdAt()).isEqualTo(createdAt);
    }

    /**
     * <b>Validates: Requirements 5.1, 5.4</b>
     */
    @DisplayName("Feature: 012_cached_search_results, Property 4: Classification of outcomes")
    @ParameterizedTest(name = "Feature: 012_cached_search_results, Property 4: Classification of outcomes "
            + "[seed={0}]")
    @MethodSource("seeds")
    void outcomesAreClassifiedAsCompletePartialOrTotalFailure(long seed) {
        Random random = new Random(seed);
        List<ProviderOutcome> outcomes = randomOutcomes(random, false);
        long successes = outcomes.stream().filter(o -> o.status() == ProviderOutcome.Status.SUCCESS).count();
        boolean complete = successes == outcomes.size();
        boolean partial = successes > 0 && successes < outcomes.size();
        boolean totalFailure = successes == 0;
        AggregatedResult result = new AggregatedResult(List.of(), outcomes);
        ResultTtl ttl = new ResultTtl(Duration.ofMinutes(5), Duration.ofSeconds(30));
        Instant now = Instant.parse("2030-01-01T00:00:00Z");

        assertThat(result.isTotalFailure()).as("total failure for %s (seed %d)", outcomes, seed)
                .isEqualTo(totalFailure);
        if (totalFailure) {
            // Saved if and only if not a total failure: a total failure cannot even become a Result_Set.
            assertThatThrownBy(() -> ResultSet.of(KEY, result, now, ttl))
                    .isInstanceOf(IllegalArgumentException.class);
            return;
        }
        ResultSet set = ResultSet.of(KEY, result, now, ttl);
        assertThat(set.isPartial()).as("partial for %s (seed %d)", outcomes, seed).isEqualTo(partial);
        assertThat(set.isPartial()).isNotEqualTo(complete);
        assertThat(set.outcomes()).isEqualTo(outcomes);
    }

    /**
     * <b>Validates: Requirements 6.1, 6.2, 6.3</b>
     */
    @DisplayName("Feature: 012_cached_search_results, Property 5: Bounded order")
    @ParameterizedTest(name = "Feature: 012_cached_search_results, Property 5: Bounded order [seed={0}]")
    @MethodSource("seeds")
    void firstOfIsTheBoundedPrefixOfThePriceThenIdOrder(long seed) {
        Random random = new Random(seed);
        int count = random.nextInt(40);
        // Few distinct prices make ties frequent, so the id tie-break is exercised.
        List<PricedItinerary> offers = new ArrayList<>(IntStream.range(0, count)
                .mapToObj(i -> itinerary(randomId(random, i), BigDecimal.valueOf(random.nextInt(8) * 10 + 5, 2)))
                .toList());
        Collections.shuffle(offers, random);
        int bound = 1 + random.nextInt(50);

        List<PricedItinerary> expected = offers.stream()
                .sorted((a, b) -> {
                    int byPrice = a.finalPrice().amount().compareTo(b.finalPrice().amount());
                    return byPrice != 0 ? byPrice : a.itineraryId().compareTo(b.itineraryId());
                })
                .limit(bound)
                .toList();
        List<PricedItinerary> before = List.copyOf(offers);

        List<PricedItinerary> actual = OfferOrder.firstOf(offers, bound);

        assertThat(actual).as("first %d of %d offers (seed %d)", bound, count, seed).isEqualTo(expected);
        assertThat(actual).hasSizeLessThanOrEqualTo(bound).hasSize(Math.min(bound, count));
        assertThat(offers).as("the input is not modified").isEqualTo(before);
    }

    // Unique ids: a unique numeric suffix plus a random prefix, mixing digits and letters in byte order.
    private static String randomId(Random random, int index) {
        char prefix = (char) ('A' + random.nextInt(4));
        return prefix + "-" + index;
    }

    private static PricedItinerary itinerary(String id, BigDecimal finalAmount) {
        FlightSegment segment = new FlightSegment("IB", "Iberia", "IB100", "MAD", "BCN",
                Instant.parse("2030-01-01T08:00:00Z"), Instant.parse("2030-01-01T10:00:00Z"));
        Money base = new Money(BigDecimal.valueOf(100, 2), "EUR");
        ProviderOffer offer = new ProviderOffer(ProviderId.ALPHA, "o-" + id, List.of(segment), base);
        return new PricedItinerary(id, offer, base, BigDecimal.ZERO, new Money(finalAmount, "EUR"));
    }

    private static List<ProviderOutcome> randomOutcomes(Random random, boolean atLeastOneSuccess) {
        ProviderOutcome.Status[] statuses = ProviderOutcome.Status.values();
        ProviderId[] providers = ProviderId.values();
        List<ProviderOutcome> outcomes = new ArrayList<>(IntStream.range(0, 1 + random.nextInt(6))
                .mapToObj(i -> new ProviderOutcome(
                        providers[random.nextInt(providers.length)],
                        statuses[random.nextInt(statuses.length)],
                        Duration.ofMillis(random.nextInt(10_000))))
                .toList());
        if (atLeastOneSuccess && outcomes.stream().noneMatch(o -> o.status() == ProviderOutcome.Status.SUCCESS)) {
            outcomes.set(0, new ProviderOutcome(ProviderId.ALPHA, ProviderOutcome.Status.SUCCESS, Duration.ZERO));
        }
        return outcomes;
    }
}
