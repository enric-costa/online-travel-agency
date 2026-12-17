package com.ota.domain;

import java.time.Duration;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.stream.IntStream;

/** Shared reading of the consecutive segment pairs of an offer, for the rules that check connections. */
final class Connections {

    private Connections() {
    }

    /** Whether any consecutive pair of segments of the offer satisfies the condition. */
    static boolean any(ProviderOffer offer, BiPredicate<FlightSegment, FlightSegment> condition) {
        List<FlightSegment> segments = offer.segments();
        return IntStream.range(0, segments.size() - 1)
                .anyMatch(i -> condition.test(segments.get(i), segments.get(i + 1)));
    }

    /** Time between the arrival of the first segment and the departure of the second; negative if they overlap. */
    static Duration layover(FlightSegment first, FlightSegment second) {
        return Duration.between(first.arrival(), second.departure());
    }
}
