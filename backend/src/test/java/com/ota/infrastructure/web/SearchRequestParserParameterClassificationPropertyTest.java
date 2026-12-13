package com.ota.infrastructure.web;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.ota.domain.OfferFilter;

class SearchRequestParserParameterClassificationPropertyTest {

    private static final int CASES = 200;
    private static final String ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final BigDecimal MAX_ALLOWED = new BigDecimal("9999999999.99");
    private static final List<String> INVALID_PRICES = List.of("", " ", "-1", "-0.01", "1.234", "1.2345", "abc",
            "1e5", "1,5", "+5", " 5", "5 ", "10000000000", "10000000000.00", "99999999999.99", "1..2", "0x10");
    private static final List<String> INVALID_CODES = List.of("", " ", "ABCD", "A-", " A", "A B", "é", "A_", "ab12",
            "A.", "*");

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 2.5, 3.7, 4.1</b>
     */
    @DisplayName("Feature: 014_search_filters_and_ui, Property 3: Parameter classification")
    @ParameterizedTest(name = "Feature: 014_search_filters_and_ui, Property 3: Parameter classification "
            + "[seed={0}]")
    @MethodSource("seeds")
    void eachFilterParameterIsAcceptedExactlyWhenValidAndAllErrorsAreReportedTogether(long seed) {
        Random random = new Random(seed);
        String maxPrice = random.nextInt(4) == 0 ? null : randomMaxPrice(random);
        List<String> carriers = random.nextInt(4) == 0 ? null : randomCarriers(random);
        boolean priceValid = maxPrice == null || isValidMaxPrice(maxPrice);
        boolean carriersValid = carriers == null || isValidCarrierList(carriers);

        List<ParameterError> errors = new ArrayList<>();
        SearchRequestParser.ParsedSearch parsed = null;
        try {
            parsed = SearchRequestParser.parse("MAD", "LHR", "2030-06-15", maxPrice, carriers);
        } catch (InvalidSearchRequestException e) {
            errors.addAll(e.errors());
        }

        List<String> expectedErrors = new ArrayList<>();
        if (!priceValid) {
            expectedErrors.add("maxPrice:INVALID_MAX_PRICE");
        }
        if (!carriersValid) {
            expectedErrors.add("carrier:INVALID_CARRIER");
        }
        assertThat(errors.stream().map(e -> e.parameter() + ":" + e.code()).toList())
                .as("errors for seed %d, maxPrice=%s, carriers=%s", seed, maxPrice, carriers)
                .containsExactlyInAnyOrderElementsOf(expectedErrors);

        if (expectedErrors.isEmpty()) {
            OfferFilter expected = new OfferFilter(
                    Optional.ofNullable(maxPrice).map(BigDecimal::new),
                    carriers == null ? Set.of() : normalised(carriers));
            assertThat(parsed).as("parsed for seed %d", seed).isNotNull();
            assertThat(parsed.filter()).isEqualTo(expected);
        } else {
            assertThat(parsed).isNull();
        }
    }

    /** Independent oracle: digits with an optional one or two digit fraction, within the limit. */
    private static boolean isValidMaxPrice(String value) {
        String[] parts = value.split("\\.", -1);
        boolean shapeOk = parts.length <= 2
                && parts[0].matches("[0-9]+")
                && (parts.length == 1 || parts[1].matches("[0-9]{1,2}"));
        return shapeOk && new BigDecimal(value).compareTo(MAX_ALLOWED) <= 0;
    }

    private static boolean isValidCarrierList(List<String> values) {
        return values.stream().allMatch(v -> v.length() >= 1 && v.length() <= 3
                && v.chars().allMatch(c -> ALPHABET.indexOf(c) >= 0))
                && normalised(values).size() <= 10;
    }

    private static Set<String> normalised(List<String> values) {
        return values.stream().map(v -> v.toUpperCase(Locale.ROOT)).collect(Collectors.toCollection(TreeSet::new));
    }

    private static String randomMaxPrice(Random random) {
        return switch (random.nextInt(6)) {
            case 0 -> INVALID_PRICES.get(random.nextInt(INVALID_PRICES.size()));
            case 1 -> List.of("0", "0.0", "0.00", "9999999999", "9999999999.99", "9999999999.9", "0.01")
                    .get(random.nextInt(7));
            default -> digits(random, 1 + random.nextInt(10))
                    + (random.nextBoolean() ? "" : "." + digits(random, 1 + random.nextInt(2)));
        };
    }

    private static List<String> randomCarriers(Random random) {
        int size = random.nextInt(15);
        boolean poisoned = random.nextInt(4) == 0;
        List<String> values = IntStream.range(0, size)
                .mapToObj(i -> randomCode(random, 1 + random.nextInt(3)))
                .collect(Collectors.toCollection(ArrayList::new));
        if (poisoned && !values.isEmpty()) {
            values.set(random.nextInt(values.size()), INVALID_CODES.get(random.nextInt(INVALID_CODES.size())));
        }
        // Repeats in other cases exercise "distinct after normalisation".
        if (!values.isEmpty() && random.nextBoolean()) {
            String repeated = values.get(random.nextInt(values.size()));
            values.add(random.nextBoolean() ? repeated.toLowerCase(Locale.ROOT) : repeated.toUpperCase(Locale.ROOT));
        }
        return values;
    }

    private static String randomCode(Random random, int length) {
        return IntStream.range(0, length)
                .mapToObj(i -> String.valueOf(ALPHABET.charAt(random.nextInt(ALPHABET.length()))))
                .collect(Collectors.joining());
    }

    private static String digits(Random random, int length) {
        return IntStream.range(0, length)
                .mapToObj(i -> String.valueOf(random.nextInt(10)))
                .collect(Collectors.joining());
    }
}
