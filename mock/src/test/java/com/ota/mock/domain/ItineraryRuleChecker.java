package com.ota.mock.domain;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.IntStream;

/**
 * Test-side restatement of the six itinerary validation rules of spec 008, with the default
 * thresholds. It deliberately does not import the backend: the mock and the backend stay
 * independent modules, so a threshold changed on one side only fails a test.
 *
 * <p>Layover of a pair = departure of the second segment minus arrival of the first.
 */
final class ItineraryRuleChecker {

    /** The rule names, declared in the fixed report order. They match the backend RuleName values. */
    enum Rule {
        ARRIVAL_NOT_AFTER_DEPARTURE,
        SAME_ORIGIN_AND_DESTINATION,
        BROKEN_ROUTE,
        OVERLAPPING_SEGMENTS,
        LAYOVER_TOO_SHORT,
        LAYOVER_TOO_LONG
    }

    static final Duration MIN_LAYOVER = Duration.ofMinutes(30);
    static final Duration MAX_LAYOVER = Duration.ofHours(12);

    private ItineraryRuleChecker() {
    }

    /** The violated rules of the itinerary, each once, in {@link Rule} declaration order. */
    static List<Rule> violations(CatalogueItinerary itinerary) {
        return violations(itinerary.segments());
    }

    static List<Rule> violations(List<Segment> segments) {
        Set<Rule> violated = Arrays.stream(Rule.values())
                .filter(rule -> isViolated(rule, segments))
                .collect(java.util.stream.Collectors.toCollection(() -> java.util.EnumSet.noneOf(Rule.class)));
        return List.copyOf(violated);
    }

    /** The layover between two consecutive segments. Negative when the second departs first. */
    static Duration layover(Segment first, Segment second) {
        return Duration.between(first.arrival(), second.departure());
    }

    private static boolean isViolated(Rule rule, List<Segment> segments) {
        return switch (rule) {
            case ARRIVAL_NOT_AFTER_DEPARTURE ->
                    anySegment(segments, s -> !s.arrival().isAfter(s.departure()));
            case SAME_ORIGIN_AND_DESTINATION ->
                    anySegment(segments, s -> s.origin().equals(s.destination()));
            case BROKEN_ROUTE ->
                    anyPair(segments, (a, b) -> !a.destination().equals(b.origin()));
            case OVERLAPPING_SEGMENTS ->
                    anyPair(segments, (a, b) -> layover(a, b).isNegative());
            case LAYOVER_TOO_SHORT ->
                    anyPair(segments, (a, b) -> !layover(a, b).isNegative()
                            && layover(a, b).compareTo(MIN_LAYOVER) < 0);
            case LAYOVER_TOO_LONG ->
                    anyPair(segments, (a, b) -> layover(a, b).compareTo(MAX_LAYOVER) > 0);
        };
    }

    private static boolean anySegment(List<Segment> segments, Predicate<Segment> test) {
        return segments.stream().anyMatch(test);
    }

    private static boolean anyPair(List<Segment> segments, java.util.function.BiPredicate<Segment, Segment> test) {
        return IntStream.range(1, segments.size())
                .anyMatch(i -> test.test(segments.get(i - 1), segments.get(i)));
    }
}
