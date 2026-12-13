package com.ota.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.Direction;
import com.ota.domain.OfferFilter;
import com.ota.domain.PageAnchor;
import com.ota.domain.SearchKey;
import com.ota.domain.SortPosition;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * Feature: 014_search_filters_and_ui, Property 4: Cursor round trip with filter.
 * For any anchor, including any {@link OfferFilter}, {@code decode(encode(anchor))} equals the anchor
 * (requirement 6.1). Generators are seeded, no property-based testing library.
 */
class CursorRoundTripWithFilterPropertyTest {

    private static final int SEEDS = 300;
    private static final String ID_CHARS = "abcXYZ019|.-_ ñé/+=\"\\";
    private static final String CARRIER_CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";

    private final CursorCodec codec = new CursorCodec("property-secret");

    @Test
    void property4_decodeOfEncodeEqualsTheAnchorForAnyFilter() {
        IntStream.range(0, SEEDS).forEach(seed -> {
            PageAnchor anchor = randomAnchor(new Random(seed));
            assertThat(codec.decode(codec.encode(anchor)))
                    .as("seed %d, anchor %s", seed, anchor)
                    .isEqualTo(anchor);
        });
    }

    private static PageAnchor randomAnchor(Random random) {
        SearchKey key = new SearchKey(LocalDate.of(2026, 1, 1).plusDays(random.nextInt(2_000)),
                letters(random, 3), letters(random, 3));
        String itinerary = IntStream.range(0, 1 + random.nextInt(40))
                .mapToObj(i -> String.valueOf(ID_CHARS.charAt(random.nextInt(ID_CHARS.length()))))
                .collect(Collectors.joining()) + "x";
        return new PageAnchor(new UUID(random.nextLong(), random.nextLong()), key,
                random.nextBoolean() ? Direction.FORWARD : Direction.BACKWARD,
                new SortPosition(BigDecimal.valueOf(1 + random.nextInt(10_000_000), random.nextInt(5)), itinerary),
                randomFilter(random));
    }

    /** Covers no filter, price only, carriers only and both, with any case and any price scale up to two. */
    private static OfferFilter randomFilter(Random random) {
        Optional<BigDecimal> maxPrice = random.nextBoolean() ? Optional.empty()
                : Optional.of(BigDecimal.valueOf(random.nextInt(10_000_000), random.nextInt(3)));
        Set<String> carriers = IntStream.range(0, random.nextInt(6))
                .mapToObj(i -> mixedCase(random, letters(random, 2)))
                .collect(Collectors.toSet());
        return new OfferFilter(maxPrice, carriers);
    }

    private static String mixedCase(Random random, String code) {
        return code.chars().mapToObj(c -> String.valueOf((char) (random.nextBoolean()
                ? Character.toLowerCase(c) : Character.toUpperCase(c)))).collect(Collectors.joining());
    }

    private static String letters(Random random, int length) {
        return random.ints(length, 0, CARRIER_CHARS.length()).mapToObj(CARRIER_CHARS::charAt)
                .map(String::valueOf).collect(Collectors.joining());
    }
}
