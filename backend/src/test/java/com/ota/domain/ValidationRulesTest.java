package com.ota.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Unit and boundary tests for each validation rule, through {@link ValidationRules}. */
class ValidationRulesTest {

    private static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");
    private static final Duration MIN = Duration.ofMinutes(30);
    private static final Duration MAX = Duration.ofHours(12);

    private static FlightSegment segment(String origin, String destination, Instant departure, Instant arrival) {
        return new FlightSegment("IB", "Iberia", "IB100", origin, destination, departure, arrival);
    }

    private static ProviderOffer offer(FlightSegment... segments) {
        return new ProviderOffer(ProviderId.ALPHA, "o-1", List.of(segments),
                new Money(new BigDecimal("100.00"), "EUR"));
    }

    /** Two valid legs BCN-MAD and MAD-LHR separated by the given layover. */
    private static ProviderOffer connection(Duration layover) {
        Instant firstArrival = T0.plus(Duration.ofHours(2));
        return offer(
                segment("BCN", "MAD", T0, firstArrival),
                segment("MAD", "LHR", firstArrival.plus(layover), firstArrival.plus(layover).plus(Duration.ofHours(2))));
    }

    @Nested
    @DisplayName("ARRIVAL_NOT_AFTER_DEPARTURE")
    class ArrivalNotAfterDeparture {

        private final ValidationRule rule = ValidationRules.arrivalNotAfterDeparture();

        @Test
        void hasItsRuleName() {
            assertThat(rule.name()).isEqualTo(RuleName.ARRIVAL_NOT_AFTER_DEPARTURE);
        }

        @Test
        void isViolatedWhenArrivalIsBeforeDeparture() {
            assertThat(rule.isViolatedBy(offer(segment("BCN", "MAD", T0, T0.minus(Duration.ofMinutes(10))))))
                    .isTrue();
        }

        @Test
        void isViolatedWhenArrivalEqualsDeparture() {
            assertThat(rule.isViolatedBy(offer(segment("BCN", "MAD", T0, T0)))).isTrue();
        }

        @Test
        void isViolatedWhenOnlyTheSecondSegmentIsDead() {
            Instant arrival = T0.plus(Duration.ofHours(2));
            Instant departure = arrival.plus(Duration.ofHours(1));
            assertThat(rule.isViolatedBy(offer(
                    segment("BCN", "MAD", T0, arrival),
                    segment("MAD", "LHR", departure, departure)))).isTrue();
        }

        @Test
        void isNotViolatedWhenArrivalIsOneSecondAfterDeparture() {
            assertThat(rule.isViolatedBy(offer(segment("BCN", "MAD", T0, T0.plusSeconds(1))))).isFalse();
        }
    }

    @Nested
    @DisplayName("SAME_ORIGIN_AND_DESTINATION")
    class SameOriginAndDestination {

        private final ValidationRule rule = ValidationRules.sameOriginAndDestination();

        @Test
        void hasItsRuleName() {
            assertThat(rule.name()).isEqualTo(RuleName.SAME_ORIGIN_AND_DESTINATION);
        }

        @Test
        void isViolatedWhenOriginEqualsDestination() {
            assertThat(rule.isViolatedBy(offer(segment("BCN", "BCN", T0, T0.plus(Duration.ofHours(1))))))
                    .isTrue();
        }

        @Test
        void isNotViolatedWhenAirportsDiffer() {
            assertThat(rule.isViolatedBy(offer(segment("BCN", "MAD", T0, T0.plus(Duration.ofHours(1))))))
                    .isFalse();
        }
    }

    @Nested
    @DisplayName("BROKEN_ROUTE")
    class BrokenRoute {

        private final ValidationRule rule = ValidationRules.brokenRoute();

        @Test
        void hasItsRuleName() {
            assertThat(rule.name()).isEqualTo(RuleName.BROKEN_ROUTE);
        }

        @Test
        void isViolatedWhenNextSegmentLeavesFromAnotherAirport() {
            Instant firstArrival = T0.plus(Duration.ofHours(2));
            Instant departure = firstArrival.plus(Duration.ofHours(1));
            assertThat(rule.isViolatedBy(offer(
                    segment("BCN", "MAD", T0, firstArrival),
                    segment("LHR", "CDG", departure, departure.plus(Duration.ofHours(1)))))).isTrue();
        }

        @Test
        void isNotViolatedWhenTheAirportsChain() {
            assertThat(rule.isViolatedBy(connection(Duration.ofHours(1)))).isFalse();
        }

        @Test
        void isNotViolatedForASingleSegment() {
            assertThat(rule.isViolatedBy(offer(segment("BCN", "MAD", T0, T0.plus(Duration.ofHours(1))))))
                    .isFalse();
        }
    }

    @Nested
    @DisplayName("OVERLAPPING_SEGMENTS")
    class OverlappingSegments {

        private final ValidationRule rule = ValidationRules.overlappingSegments();

        @Test
        void hasItsRuleName() {
            assertThat(rule.name()).isEqualTo(RuleName.OVERLAPPING_SEGMENTS);
        }

        @Test
        void isViolatedWhenTheSecondSegmentDepartsBeforeTheFirstArrives() {
            assertThat(rule.isViolatedBy(connection(Duration.ofMinutes(-10)))).isTrue();
        }

        @Test
        void isViolatedByOneSecondOfOverlap() {
            assertThat(rule.isViolatedBy(connection(Duration.ofSeconds(-1)))).isTrue();
        }

        @Test
        void isNotViolatedByAZeroLayover() {
            assertThat(rule.isViolatedBy(connection(Duration.ZERO))).isFalse();
        }

        @Test
        void isNotViolatedByAPositiveLayover() {
            assertThat(rule.isViolatedBy(connection(Duration.ofHours(1)))).isFalse();
        }
    }

    @Nested
    @DisplayName("LAYOVER_TOO_SHORT")
    class LayoverTooShort {

        private final ValidationRule rule = ValidationRules.layoverTooShort(MIN);

        @Test
        void hasItsRuleName() {
            assertThat(rule.name()).isEqualTo(RuleName.LAYOVER_TOO_SHORT);
        }

        @Test
        void isViolatedOneMinuteBelowTheMinimum() {
            assertThat(rule.isViolatedBy(connection(MIN.minusMinutes(1)))).isTrue();
        }

        @Test
        void isNotViolatedAtTheMinimum() {
            assertThat(rule.isViolatedBy(connection(MIN))).isFalse();
        }

        @Test
        void isViolatedByAZeroLayover() {
            assertThat(rule.isViolatedBy(connection(Duration.ZERO))).isTrue();
        }

        @Test
        void isNotViolatedByANegativeLayover() {
            assertThat(rule.isViolatedBy(connection(Duration.ofMinutes(-5)))).isFalse();
        }

        @Test
        void isNotViolatedForAnyNonNegativeLayoverWhenTheMinimumIsZero() {
            ValidationRule zeroMin = ValidationRules.layoverTooShort(Duration.ZERO);
            assertThat(zeroMin.isViolatedBy(connection(Duration.ZERO))).isFalse();
            assertThat(zeroMin.isViolatedBy(connection(Duration.ofSeconds(1)))).isFalse();
            assertThat(zeroMin.isViolatedBy(connection(Duration.ofHours(5)))).isFalse();
        }
    }

    @Nested
    @DisplayName("LAYOVER_TOO_LONG")
    class LayoverTooLong {

        private final ValidationRule rule = ValidationRules.layoverTooLong(MAX);

        @Test
        void hasItsRuleName() {
            assertThat(rule.name()).isEqualTo(RuleName.LAYOVER_TOO_LONG);
        }

        @Test
        void isNotViolatedAtTheMaximum() {
            assertThat(rule.isViolatedBy(connection(MAX))).isFalse();
        }

        @Test
        void isViolatedOneMinuteAboveTheMaximum() {
            assertThat(rule.isViolatedBy(connection(MAX.plusMinutes(1)))).isTrue();
        }

        @Test
        void isNotViolatedByAShortLayover() {
            assertThat(rule.isViolatedBy(connection(Duration.ofMinutes(45)))).isFalse();
        }
    }

    @Test
    @DisplayName("every layover boundary maps to exactly the expected rules under the default policy")
    void layoverBoundariesUnderTheDefaultPolicy() {
        ItineraryValidator validator = ItineraryValidator.standard(LayoverPolicy.defaults());

        assertThat(validator.violations(connection(MIN.minusMinutes(1)))).containsExactly(RuleName.LAYOVER_TOO_SHORT);
        assertThat(validator.violations(connection(MIN))).isEmpty();
        assertThat(validator.violations(connection(MAX))).isEmpty();
        assertThat(validator.violations(connection(MAX.plusMinutes(1)))).containsExactly(RuleName.LAYOVER_TOO_LONG);
        assertThat(validator.violations(connection(Duration.ZERO))).containsExactly(RuleName.LAYOVER_TOO_SHORT);
        assertThat(validator.violations(connection(Duration.ofMinutes(-1))))
                .containsExactly(RuleName.OVERLAPPING_SEGMENTS);
    }

    @Test
    @DisplayName("a segment arriving exactly when it departs breaks only ARRIVAL_NOT_AFTER_DEPARTURE")
    void arrivalEqualToDepartureBreaksOnlyItsRule() {
        ItineraryValidator validator = ItineraryValidator.standard(LayoverPolicy.defaults());

        assertThat(validator.violations(offer(segment("BCN", "MAD", T0, T0))))
                .containsExactly(RuleName.ARRIVAL_NOT_AFTER_DEPARTURE);
    }

    @Test
    @DisplayName("with a minimum of zero a zero layover is valid")
    void zeroMinimumAcceptsAZeroLayover() {
        ItineraryValidator validator = ItineraryValidator.standard(new LayoverPolicy(Duration.ZERO, MAX));

        assertThat(validator.isValid(connection(Duration.ZERO))).isTrue();
        assertThat(validator.violations(connection(Duration.ofSeconds(-1))))
                .containsExactly(RuleName.OVERLAPPING_SEGMENTS);
    }
}
