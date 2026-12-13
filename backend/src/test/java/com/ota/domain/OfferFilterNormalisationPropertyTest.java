package com.ota.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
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

class OfferFilterNormalisationPropertyTest {

    private static final int CASES = 150;
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 3.6, 6.4</b>
     */
    @DisplayName("Feature: 014_search_filters_and_ui, Property 2: Filter normalisation and equality are order, "
            + "case and scale insensitive")
    @ParameterizedTest(name = "Feature: 014_search_filters_and_ui, Property 2: Filter normalisation and equality "
            + "are order, case and scale insensitive [seed={0}]")
    @MethodSource("seeds")
    void normalisationAndEqualityIgnoreOrderCaseAndScale(long seed) {
        Random random = new Random(seed);
        Set<String> codes = randomCodes(random);
        Optional<BigDecimal> maxPrice = random.nextInt(4) == 0 ? Optional.empty()
                : Optional.of(BigDecimal.valueOf(random.nextInt(1_000_000), random.nextInt(3)));

        OfferFilter original = new OfferFilter(maxPrice, codes);
        OfferFilter rebuilt = new OfferFilter(maxPrice.map(p -> rescaled(p, random)), disguised(codes, random));

        assertThat(rebuilt).as("filter for seed %d", seed).isEqualTo(original);
        assertThat(rebuilt).hasSameHashCodeAs(original);
        assertThat(rebuilt.carriers()).as("carriers for seed %d", seed)
                .containsExactlyElementsOf(new TreeSet<>(codes));
        assertThat(rebuilt.maxPrice().map(BigDecimal::scale)).as("scale for seed %d", seed)
                .isEqualTo(maxPrice.map(p -> 2));
    }

    private static Set<String> randomCodes(Random random) {
        return IntStream.range(0, random.nextInt(8))
                .mapToObj(i -> IntStream.range(0, 1 + random.nextInt(3))
                        .mapToObj(j -> String.valueOf(ALPHABET.charAt(random.nextInt(ALPHABET.length()))))
                        .collect(Collectors.joining()))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    /** The same codes in another order, with random case, padding and repeats. */
    private static Set<String> disguised(Set<String> codes, Random random) {
        List<String> variants = new ArrayList<>();
        codes.forEach(code -> IntStream.rangeClosed(1, 1 + random.nextInt(3))
                .forEach(i -> variants.add(padding(random) + randomCase(code, random) + padding(random))));
        Collections.shuffle(variants, random);
        return new LinkedHashSet<>(variants);
    }

    private static BigDecimal rescaled(BigDecimal price, Random random) {
        return price.setScale(Math.max(price.scale(), 2) + random.nextInt(4));
    }

    private static String padding(Random random) {
        return " ".repeat(random.nextInt(3));
    }

    private static String randomCase(String text, Random random) {
        return text.chars()
                .mapToObj(c -> String.valueOf((char) (random.nextBoolean()
                        ? Character.toLowerCase(c) : Character.toUpperCase(c))))
                .collect(Collectors.joining());
    }
}
