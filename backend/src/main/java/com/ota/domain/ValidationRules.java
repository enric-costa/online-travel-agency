package com.ota.domain;

import java.time.Duration;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.stream.IntStream;

/**
 * The six itinerary validation rules. Segment rules check every segment of an offer; connection
 * rules check every consecutive pair of segments, so a one-segment offer has no pair to violate.
 */
public final class ValidationRules {

    private ValidationRules() {
    }

    /** Violated when a segment does not arrive strictly after it departs. */
    public static ValidationRule arrivalNotAfterDeparture() {
        return segmentRule(RuleName.ARRIVAL_NOT_AFTER_DEPARTURE,
                segment -> !segment.arrival().isAfter(segment.departure()));
    }

    /** Violated when a segment lands at the airport it leaves from. */
    public static ValidationRule sameOriginAndDestination() {
        return segmentRule(RuleName.SAME_ORIGIN_AND_DESTINATION,
                segment -> segment.origin().equals(segment.destination()));
    }

    /** Violated when a segment does not leave from the airport where the previous one landed. */
    public static ValidationRule brokenRoute() {
        return connectionRule(RuleName.BROKEN_ROUTE,
                (first, second) -> !first.destination().equals(second.origin()));
    }

    /** Violated when a segment departs before the previous one has arrived (negative layover). */
    public static ValidationRule overlappingSegments() {
        return connectionRule(RuleName.OVERLAPPING_SEGMENTS,
                (first, second) -> layover(first, second).isNegative());
    }

    /** Violated when a layover is zero or positive and shorter than {@code min}. */
    public static ValidationRule layoverTooShort(Duration min) {
        return connectionRule(RuleName.LAYOVER_TOO_SHORT, (first, second) -> {
            Duration layover = layover(first, second);
            return !layover.isNegative() && layover.compareTo(min) < 0;
        });
    }

    /** Violated when a layover is longer than {@code max}. */
    public static ValidationRule layoverTooLong(Duration max) {
        return connectionRule(RuleName.LAYOVER_TOO_LONG,
                (first, second) -> layover(first, second).compareTo(max) > 0);
    }

    /** All six rules, in {@link RuleName} order, with the thresholds of the given policy. */
    public static List<ValidationRule> standard(LayoverPolicy policy) {
        return List.of(
                arrivalNotAfterDeparture(),
                sameOriginAndDestination(),
                brokenRoute(),
                overlappingSegments(),
                layoverTooShort(policy.min()),
                layoverTooLong(policy.max()));
    }

    private static Duration layover(FlightSegment first, FlightSegment second) {
        return Duration.between(first.arrival(), second.departure());
    }

    private static ValidationRule segmentRule(RuleName name, Predicate<FlightSegment> violated) {
        return new NamedRule(name, offer -> offer.segments().stream().anyMatch(violated));
    }

    private static ValidationRule connectionRule(RuleName name, BiPredicate<FlightSegment, FlightSegment> violated) {
        return new NamedRule(name, offer -> {
            List<FlightSegment> segments = offer.segments();
            return IntStream.range(0, segments.size() - 1)
                    .anyMatch(i -> violated.test(segments.get(i), segments.get(i + 1)));
        });
    }

    private record NamedRule(RuleName name, Predicate<ProviderOffer> violation) implements ValidationRule {

        @Override
        public boolean isViolatedBy(ProviderOffer offer) {
            return violation.test(offer);
        }
    }
}
