package com.ota.domain;

import java.time.LocalDate;
import java.util.Random;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class SearchKeyEquivalencePropertyTest {

    private static final int CASES = 200;
    // Small pools make equal components frequent, so both sides of the iff are exercised.
    private static final String[] CODES = {"MAD", "BCN", "LHR", "jfk"};
    private static final LocalDate[] DATES = {LocalDate.of(2030, 1, 1), LocalDate.of(2030, 1, 2)};

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 2.1, 2.2, 2.3</b>
     */
    @DisplayName("Feature: 012_cached_search_results, Property 1: Search key equivalence")
    @ParameterizedTest(name = "Feature: 012_cached_search_results, Property 1: Search key equivalence [seed={0}]")
    @MethodSource("seeds")
    void keysAreEqualIffDateAndCodesMatchIgnoringCase(long seed) {
        Random random = new Random(seed);
        FlightSearch first = randomSearch(random);
        FlightSearch second = randomSearch(random);

        boolean sameComponents = first.date().equals(second.date())
                && first.origin().equalsIgnoreCase(second.origin())
                && first.destination().equalsIgnoreCase(second.destination());

        assertThat(SearchKey.of(first).equals(SearchKey.of(second)))
                .as("equality for seed %d: %s vs %s", seed, first, second)
                .isEqualTo(sameComponents);
        if (sameComponents) {
            assertThat(SearchKey.of(first)).hasSameHashCodeAs(SearchKey.of(second));
        }
    }

    /**
     * <b>Validates: Requirements 2.2</b>
     */
    @DisplayName("Feature: 012_cached_search_results, Property 1: Letter case never changes the key")
    @ParameterizedTest(name = "Feature: 012_cached_search_results, Property 1: Letter case never changes the key "
            + "[seed={0}]")
    @MethodSource("seeds")
    void letterCaseNeverChangesTheKey(long seed) {
        Random random = new Random(seed);
        FlightSearch base = randomSearch(random);

        SearchKey disguised = new SearchKey(base.date(), randomCase(base.origin(), random),
                randomCase(base.destination(), random));

        assertThat(disguised).isEqualTo(SearchKey.of(base));
        assertThat(disguised.origin()).isUpperCase();
        assertThat(disguised.destination()).isUpperCase();
    }

    private static FlightSearch randomSearch(Random random) {
        return new FlightSearch(
                randomCase(CODES[random.nextInt(CODES.length)], random),
                randomCase(CODES[random.nextInt(CODES.length)], random),
                DATES[random.nextInt(DATES.length)]);
    }

    private static String randomCase(String text, Random random) {
        return text.chars()
                .mapToObj(c -> String.valueOf((char) (random.nextBoolean()
                        ? Character.toLowerCase(c) : Character.toUpperCase(c))))
                .collect(Collectors.joining());
    }
}
