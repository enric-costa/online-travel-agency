package com.ota.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Unit tests for {@link LayoverPolicy} and the {@link ItineraryValidator} constructor and multi-rule behaviour. */
class LayoverPolicyAndValidatorTest {

    private static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");

    private static ProviderOffer offer(FlightSegment... segments) {
        return new ProviderOffer(ProviderId.BETA, "o-2", List.of(segments),
                new Money(new BigDecimal("50.00"), "EUR"));
    }

    private static FlightSegment segment(String origin, String destination, Instant departure, Instant arrival) {
        return new FlightSegment("VY", "Vueling", "VY200", origin, destination, departure, arrival);
    }

    @Test
    void defaultsAreThirtyMinutesAndTwelveHours() {
        LayoverPolicy defaults = LayoverPolicy.defaults();

        assertThat(defaults.min()).isEqualTo(Duration.ofMinutes(30));
        assertThat(defaults.max()).isEqualTo(Duration.ofHours(12));
    }

    @Test
    void acceptsAZeroMinimumAndEqualBounds() {
        assertThatCode(() -> new LayoverPolicy(Duration.ZERO, Duration.ofMinutes(1))).doesNotThrowAnyException();
        assertThatCode(() -> new LayoverPolicy(Duration.ofHours(1), Duration.ofHours(1))).doesNotThrowAnyException();
    }

    @Test
    void rejectsNullBounds() {
        assertThatThrownBy(() -> new LayoverPolicy(null, Duration.ofHours(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LayoverPolicy(Duration.ZERO, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsANegativeMinimum() {
        assertThatThrownBy(() -> new LayoverPolicy(Duration.ofMinutes(-1), Duration.ofHours(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("PT-1M");
    }

    @Test
    void rejectsAZeroOrNegativeMaximum() {
        assertThatThrownBy(() -> new LayoverPolicy(Duration.ZERO, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LayoverPolicy(Duration.ZERO, Duration.ofMinutes(-5)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsAMaximumShorterThanTheMinimumAndNamesBoth() {
        assertThatThrownBy(() -> new LayoverPolicy(Duration.ofHours(2), Duration.ofHours(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("PT1H")
                .hasMessageContaining("PT2H");
    }

    @Test
    void validatorRejectsANullOrEmptyRuleList() {
        assertThatThrownBy(() -> new ItineraryValidator(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ItineraryValidator(List.of())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void validatorRejectsANullRule() {
        List<ValidationRule> rules = new ArrayList<>(Arrays.asList(ValidationRules.brokenRoute(), null));

        assertThatThrownBy(() -> new ItineraryValidator(rules)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void validatorRejectsTwoRulesWithTheSameName() {
        List<ValidationRule> rules = List.of(ValidationRules.brokenRoute(), ValidationRules.brokenRoute());

        assertThatThrownBy(() -> new ItineraryValidator(rules)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void standardValidatorRejectsANullPolicy() {
        assertThatThrownBy(() -> ItineraryValidator.standard(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void validatorRejectsANullOffer() {
        ItineraryValidator validator = ItineraryValidator.standard(LayoverPolicy.defaults());

        assertThatThrownBy(() -> validator.violations(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("an offer breaking two rules reports both once, in RuleName order")
    void offerBreakingTwoRulesReportsBoth() {
        ItineraryValidator validator = ItineraryValidator.standard(LayoverPolicy.defaults());
        Instant firstArrival = T0.plus(Duration.ofHours(2));
        Instant secondDeparture = firstArrival.plus(Duration.ofMinutes(10)); // short layover
        // Second leg lands where it starts (same origin and destination) after a short layover.
        ProviderOffer broken = offer(
                segment("BCN", "MAD", T0, firstArrival),
                segment("MAD", "MAD", secondDeparture, secondDeparture.plus(Duration.ofHours(1))));

        assertThat(validator.violations(broken))
                .containsExactly(RuleName.SAME_ORIGIN_AND_DESTINATION, RuleName.LAYOVER_TOO_SHORT);
        assertThat(validator.isValid(broken)).isFalse();
    }

    @Test
    void validatorRunsEveryRuleAndKeepsTheOfferUnchanged() {
        ItineraryValidator validator = ItineraryValidator.standard(LayoverPolicy.defaults());
        Instant firstArrival = T0.plus(Duration.ofHours(2));
        ProviderOffer valid = offer(
                segment("BCN", "MAD", T0, firstArrival),
                segment("MAD", "LHR", firstArrival.plus(Duration.ofHours(1)), firstArrival.plus(Duration.ofHours(3))));
        ProviderOffer copy = new ProviderOffer(valid.provider(), valid.offerId(), valid.segments(), valid.price());

        assertThat(validator.violations(valid)).isEmpty();
        assertThat(validator.isValid(valid)).isTrue();
        assertThat(valid).isEqualTo(copy);
    }
}
