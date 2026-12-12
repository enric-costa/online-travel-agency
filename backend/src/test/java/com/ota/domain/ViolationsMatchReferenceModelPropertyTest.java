package com.ota.domain;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class ViolationsMatchReferenceModelPropertyTest {

    static LongStream seeds() {
        return LongStream.range(0, 200);
    }

    /**
     * **Validates: Requirements 3.1, 3.2, 3.7**
     */
    @DisplayName("Feature: 008_itinerary_validation, Property 3: Violations equal the reference model, "
            + "each rule once in RuleName order, and valid iff none")
    @ParameterizedTest(name = "seed {0}")
    @MethodSource("seeds")
    void violationsMatchReferenceModel(long seed) {
        ValidationOfferGenerator generator = new ValidationOfferGenerator(seed);
        LayoverPolicy policy = generator.policy();
        ProviderOffer valid = generator.validOffer(policy);
        ItineraryValidator validator = ItineraryValidator.standard(policy);

        List<ProviderOffer> offers = List.of(
                valid,
                generator.breakOneCondition(valid, policy).offer(),
                generator.breakSeveralConditions(valid, policy).offer());

        offers.forEach(offer -> {
            List<RuleName> expected = expectedViolations(offer, policy);
            List<RuleName> actual = validator.violations(offer);

            assertThat(actual).as("seed %d, policy %s, offer %s", seed, policy, offer).isEqualTo(expected);
            assertThat(actual).doesNotHaveDuplicates().isSorted();
            assertThat(validator.isValid(offer)).isEqualTo(expected.isEmpty());
        });
    }

    /** Independent model: states each rule directly from the requirements, without ValidationRules. */
    private static List<RuleName> expectedViolations(ProviderOffer offer, LayoverPolicy policy) {
        List<FlightSegment> segments = offer.segments();
        Set<RuleName> found = EnumSet.noneOf(RuleName.class);
        for (FlightSegment segment : segments) {
            if (!segment.arrival().isAfter(segment.departure())) {
                found.add(RuleName.ARRIVAL_NOT_AFTER_DEPARTURE);
            }
            if (segment.origin().equals(segment.destination())) {
                found.add(RuleName.SAME_ORIGIN_AND_DESTINATION);
            }
        }
        for (int i = 0; i + 1 < segments.size(); i++) {
            FlightSegment first = segments.get(i);
            FlightSegment second = segments.get(i + 1);
            long layoverSeconds = second.departure().getEpochSecond() - first.arrival().getEpochSecond();
            Duration layover = Duration.ofSeconds(layoverSeconds);
            if (!first.destination().equals(second.origin())) {
                found.add(RuleName.BROKEN_ROUTE);
            }
            if (layoverSeconds < 0) {
                found.add(RuleName.OVERLAPPING_SEGMENTS);
            } else if (layover.compareTo(policy.min()) < 0) {
                found.add(RuleName.LAYOVER_TOO_SHORT);
            }
            if (layover.compareTo(policy.max()) > 0) {
                found.add(RuleName.LAYOVER_TOO_LONG);
            }
        }
        return new ArrayList<>(found);
    }
}
