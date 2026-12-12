package com.ota.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.LongStream;

class ValidOffersHaveNoViolationsPropertyTest {

    static LongStream seeds() {
        return LongStream.range(0, 150);
    }

    /**
     * **Validates: Requirements 1.3, 1.5, 2.2, 2.4, 2.10, 3.2**
     */
    @DisplayName("Feature: 008_itinerary_validation, Property 1: Valid offers have no violations")
    @ParameterizedTest(name = "seed {0}")
    @MethodSource("seeds")
    void validOffersHaveNoViolations(long seed) {
        ValidationOfferGenerator generator = new ValidationOfferGenerator(seed);
        LayoverPolicy policy = generator.policy();
        ProviderOffer offer = generator.validOffer(policy);

        ItineraryValidator validator = ItineraryValidator.standard(policy);

        assertThat(validator.violations(offer)).as("seed %d, policy %s, offer %s", seed, policy, offer).isEmpty();
        assertThat(validator.isValid(offer)).isTrue();
    }
}
