package com.ota.domain;

import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class ValidationBreakOneConditionPropertyTest {

    private static final int CASES = 300;

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 1.1, 1.4, 1.6, 2.1, 2.3, 2.5, 2.7, 2.9</b>
     */
    @DisplayName("Feature: 008_itinerary_validation, Property 2: Breaking one condition reports the matching rule")
    @ParameterizedTest(name = "Feature: 008_itinerary_validation, Property 2: Breaking one condition reports "
            + "the matching rule [seed={0}]")
    @MethodSource("seeds")
    void breakingOneConditionReportsTheMatchingRule(long seed) {
        ValidationOfferGenerator generator = new ValidationOfferGenerator(seed);
        LayoverPolicy policy = generator.policy();
        ProviderOffer valid = generator.validOffer(policy);

        ValidationOfferGenerator.Broken broken = generator.breakOneCondition(valid, policy);

        assertThat(ItineraryValidator.standard(policy).violations(broken.offer()))
                .as("seed %d, policy %s, expected %s", seed, policy, broken.rule())
                .contains(broken.rule());
    }
}
